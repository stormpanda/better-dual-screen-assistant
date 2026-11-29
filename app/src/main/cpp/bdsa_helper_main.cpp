#include <android/log.h>
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <deque>
#include <string>
#include <vector>

namespace {

constexpr const char* kTag = "BDSANativeHelper";
constexpr const char* kSocketName = "bdsa_native_helper_v1";
constexpr const char* kAppPackageDefault = "com.stormpanda.betterdualscreenassistant";
constexpr const char* kWakeLockName = "BDSA_StockBroadcast";
constexpr uint32_t kProtocolVersion = 1;
constexpr size_t kMaxPayloadBytes = 256 * 1024;

// Timing & resilience constants (parity with PrivilegedHelperMain)
constexpr int64_t kWatchdogPollIntervalMs = 250;
constexpr int64_t kWatchdogSleepPollIntervalMs = 2000;
constexpr int64_t kWatchdogSleepPausedPollIntervalMs = 30000;
constexpr int64_t kRespawnRetryIntervalMs = 1500;
constexpr int64_t kRestartGraceMs = 3000;
constexpr int64_t kRapidCrashUptimeThresholdMs = 3000;
constexpr int kMaxRapidCrashes = 8;
constexpr int kMaxUnregisteredRespawnAttempts = 6;
constexpr int64_t kRespawnSleepWindowMs = 10LL * 60LL * 1000LL;
constexpr size_t kMaxSleepRespawnsPerWindow = 5;
constexpr int64_t kSleepRespawnBackoffMs[] = {5000, 15000, 30000, 60000};

constexpr int64_t kStockBroadcastLegacyRefreezeMs = 350;
constexpr int64_t kStockBroadcastModernRefreezeMs = 600;
constexpr int64_t kStockMonitorIntervalMs = 5000;
constexpr int64_t kStockResuppressWindowMs = 60000;
constexpr int64_t kStockResuppressBackoffMs[] = {3000, 3000, 15000, 60000, 300000};
constexpr int64_t kStockSpawnWaitTimeoutMs = 2500;
constexpr int64_t kStockStartupWaitTimeoutMs = 2500;
constexpr int64_t kStockStartupSettleMs = 200;
constexpr int64_t kStockPollIntervalMs = 80;

enum OpCode : uint32_t {
    OP_PING = 1,
    OP_REGISTER_CLIENT = 2,
    OP_UPDATE_WATCHDOG_STATE = 3,
    OP_SET_DEVICE_INTERACTIVE = 4,
    OP_READ_FILE = 5,
    OP_GET_SYSTEM_PROP = 6,
    OP_SET_SYSTEM_PROP = 7,
    OP_SET_BACKLIGHT_POWER = 8,
    OP_PUT_SYSTEM_SETTING = 9,
    OP_SET_STOCK_SUPPRESSION_ACTIVE = 10,
    OP_IS_STOCK_ASSISTANT_ACTIVE = 11,
    OP_SUPPRESS_STOCK_ASSISTANT = 12,
    OP_SET_STOCK_FROZEN_FOR_BROADCAST = 13,
    OP_FORCE_STOP_PACKAGE = 14,
    OP_LOCK_SCREEN = 15,
    OP_GET_SF_FLIPS = 16,
    OP_GET_DIAGNOSTICS = 17,
    OP_SHUTDOWN = 18,
};

enum StatusCode : int32_t {
    STATUS_OK = 0,
    STATUS_ERR_BAD_REQUEST = -1,
    STATUS_ERR_FORBIDDEN = -2,
    STATUS_ERR_UNKNOWN_OP = -3,
    STATUS_ERR_IO = -4,
};

volatile sig_atomic_t g_should_exit = 0;

void handle_signal(int /*sig*/) {
    g_should_exit = 1;
}

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, kTag, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, kTag, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, kTag, __VA_ARGS__)

int64_t elapsed_ms() {
    struct timespec ts {};
    clock_gettime(CLOCK_BOOTTIME, &ts);
    return static_cast<int64_t>(ts.tv_sec) * 1000LL + static_cast<int64_t>(ts.tv_nsec / 1000000LL);
}

int android_sdk_int() {
    char buf[PROP_VALUE_MAX] = {};
    int len = __system_property_get("ro.build.version.sdk", buf);
    if (len <= 0) return 33;
    return atoi(buf);
}

std::string trim_copy(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && isspace(static_cast<unsigned char>(s[start]))) ++start;
    size_t end = s.size();
    while (end > start && isspace(static_cast<unsigned char>(s[end - 1]))) --end;
    return s.substr(start, end - start);
}

bool is_valid_package_name(const std::string& pkg) {
    if (pkg.empty() || pkg.size() > 160) return false;
    bool has_dot = false;
    bool segment_start = true;
    for (char c : pkg) {
        if (segment_start) {
            if (!isalpha(static_cast<unsigned char>(c))) return false;
            segment_start = false;
        } else if (c == '.') {
            has_dot = true;
            segment_start = true;
        } else if (!(isalnum(static_cast<unsigned char>(c)) || c == '_')) {
            return false;
        }
    }
    return has_dot && !segment_start;
}

bool is_valid_setting_key(const std::string& key) {
    if (key.empty() || key.size() > 128) return false;
    for (char c : key) {
        if (!(isalnum(static_cast<unsigned char>(c)) || c == '_' || c == '.' || c == ':' || c == '-')) {
            return false;
        }
    }
    return true;
}

bool write_sysfs_string(const char* path, const std::string& value) {
    int fd = open(path, O_WRONLY | O_CLOEXEC);
    if (fd < 0) return false;
    ssize_t written = write(fd, value.data(), value.size());
    close(fd);
    return written == static_cast<ssize_t>(value.size());
}

std::string read_small_file(const char* path, size_t max_bytes = 65536) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return "";
    std::string out;
    char buf[4096];
    while (out.size() < max_bytes) {
        ssize_t n = read(fd, buf, std::min(sizeof(buf), max_bytes - out.size()));
        if (n <= 0) break;
        out.append(buf, static_cast<size_t>(n));
    }
    close(fd);
    return out;
}

bool exec_argv_capture(const std::vector<std::string>& args, std::string* stdout_out, int timeout_ms = 5000) {
    if (args.empty()) return false;
    int pipefd[2] = {-1, -1};
    if (stdout_out) {
        if (pipe2(pipefd, O_CLOEXEC) != 0) return false;
    }

    pid_t pid = fork();
    if (pid < 0) {
        if (pipefd[0] >= 0) close(pipefd[0]);
        if (pipefd[1] >= 0) close(pipefd[1]);
        return false;
    }

    if (pid == 0) {
        int devnull = open("/dev/null", O_RDWR);
        if (devnull >= 0) {
            dup2(devnull, STDIN_FILENO);
            if (!stdout_out) dup2(devnull, STDOUT_FILENO);
            dup2(devnull, STDERR_FILENO);
            if (devnull > 2) close(devnull);
        }
        if (stdout_out) {
            close(pipefd[0]);
            dup2(pipefd[1], STDOUT_FILENO);
            close(pipefd[1]);
        }
        std::vector<char*> c_args;
        c_args.reserve(args.size() + 1);
        for (const auto& s : args) c_args.push_back(const_cast<char*>(s.c_str()));
        c_args.push_back(nullptr);
        execvp(c_args[0], c_args.data());
        _exit(127);
    }

    if (stdout_out) {
        close(pipefd[1]);
        stdout_out->clear();
        struct pollfd pfd {
            pipefd[0], POLLIN, 0
        };
        int64_t deadline = elapsed_ms() + timeout_ms;
        char buf[4096];
        while (true) {
            int64_t rem = deadline - elapsed_ms();
            if (rem <= 0) break;
            int r = poll(&pfd, 1, static_cast<int>(rem));
            if (r <= 0) break;
            ssize_t n = read(pipefd[0], buf, sizeof(buf));
            if (n <= 0) break;
            if (stdout_out->size() < kMaxPayloadBytes) {
                stdout_out->append(buf, static_cast<size_t>(n));
            }
        }
        close(pipefd[0]);
    }

    int status = 0;
    int64_t wait_deadline = elapsed_ms() + timeout_ms;
    while (true) {
        pid_t w = waitpid(pid, &status, WNOHANG);
        if (w == pid) {
            return WIFEXITED(status) && WEXITSTATUS(status) == 0;
        }
        if (w < 0) return false;
        if (elapsed_ms() >= wait_deadline) {
            kill(pid, SIGKILL);
            waitpid(pid, &status, 0);
            return false;
        }
        usleep(10000);
    }
}

bool read_exact(int fd, void* dst, size_t len) {
    auto* p = static_cast<uint8_t*>(dst);
    size_t got = 0;
    while (got < len) {
        ssize_t n = recv(fd, p + got, len - got, 0);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (n == 0) return false;
        got += static_cast<size_t>(n);
    }
    return true;
}

bool write_exact(int fd, const void* src, size_t len) {
    const auto* p = static_cast<const uint8_t*>(src);
    size_t sent = 0;
    while (sent < len) {
        ssize_t n = send(fd, p + sent, len - sent, MSG_NOSIGNAL);
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        sent += static_cast<size_t>(n);
    }
    return true;
}

class ByteReader {
public:
    explicit ByteReader(const std::vector<uint8_t>& buf) : buf_(buf) {}

    bool read_u8(uint8_t* out) {
        if (pos_ + 1 > buf_.size()) return false;
        *out = buf_[pos_++];
        return true;
    }

    bool read_i32(int32_t* out) {
        if (pos_ + 4 > buf_.size()) return false;
        uint32_t v = static_cast<uint32_t>(buf_[pos_]) |
                     (static_cast<uint32_t>(buf_[pos_ + 1]) << 8) |
                     (static_cast<uint32_t>(buf_[pos_ + 2]) << 16) |
                     (static_cast<uint32_t>(buf_[pos_ + 3]) << 24);
        pos_ += 4;
        *out = static_cast<int32_t>(v);
        return true;
    }

    bool read_string(std::string* out) {
        int32_t len = 0;
        if (!read_i32(&len) || len < 0 || static_cast<size_t>(len) > buf_.size() - pos_) return false;
        out->assign(reinterpret_cast<const char*>(buf_.data() + pos_), static_cast<size_t>(len));
        pos_ += static_cast<size_t>(len);
        return true;
    }

private:
    const std::vector<uint8_t>& buf_;
    size_t pos_ = 0;
};

class ByteWriter {
public:
    void write_u8(uint8_t v) { buf_.push_back(v); }

    void write_i32(int32_t v) {
        auto u = static_cast<uint32_t>(v);
        buf_.push_back(static_cast<uint8_t>(u & 0xff));
        buf_.push_back(static_cast<uint8_t>((u >> 8) & 0xff));
        buf_.push_back(static_cast<uint8_t>((u >> 16) & 0xff));
        buf_.push_back(static_cast<uint8_t>((u >> 24) & 0xff));
    }

    void write_string(const std::string& s) {
        write_i32(static_cast<int32_t>(s.size()));
        buf_.insert(buf_.end(), s.begin(), s.end());
    }

    const std::vector<uint8_t>& data() const { return buf_; }

private:
    std::vector<uint8_t> buf_;
};

struct DaemonState {
    std::string app_pkg = kAppPackageDefault;
    std::string stock_pkg = "com.odin.dualscreen.assistant";
    bool replace_stock_preferred = false;
    bool blank_via_backlight_sysfs = false;
    bool panel0_blanked = false;
    bool panel1_blanked = false;
    bool os_theme_active_hint = false;
    bool device_interactive = true;

    uid_t allowed_app_uid = 0;

    int control_fd = -1;
    int superseded_control_fd = -1;
    int64_t daemon_started_elapsed_ms = 0;
    bool client_registered_ever = false;
    int64_t client_connected_elapsed_ms = 0;
    int64_t client_disconnected_elapsed_ms = 0;
    int64_t last_respawn_attempt_ms = 0;
    int rapid_crash_count = 0;
    int unregistered_respawn_attempts = 0;
    bool sleep_respawn_paused = false;
    std::deque<int64_t> recent_sleep_respawns;

    // Stock suppression state
    bool stock_suppression_enabled = false;
    pid_t cached_stock_pid = -1;
    pid_t last_verified_windowless_pid = -1;
    pid_t temp_unfrozen_pid = -1;
    int64_t temp_unfreeze_deadline_ms = 0;
    bool wakelock_held = false;
    int64_t last_stock_monitor_ms = 0;
    int64_t last_resuppress_attempt_ms = 0;
    int resuppress_failure_streak = 0;
    std::deque<int64_t> recent_resuppress_attempts;
};

uid_t resolve_uid_from_packages_list(const std::string& pkg) {
    std::string content = read_small_file("/data/system/packages.list", 512 * 1024);
    if (content.empty()) return 0;
    size_t pos = 0;
    while (pos < content.size()) {
        size_t eol = content.find('\n', pos);
        if (eol == std::string::npos) eol = content.size();
        size_t sp1 = content.find(' ', pos);
        if (sp1 != std::string::npos && sp1 < eol) {
            if (content.compare(pos, sp1 - pos, pkg) == 0) {
                size_t sp2 = content.find(' ', sp1 + 1);
                if (sp2 == std::string::npos || sp2 > eol) sp2 = eol;
                unsigned long uid = strtoul(content.substr(sp1 + 1, sp2 - (sp1 + 1)).c_str(), nullptr, 10);
                if (uid > 0) return static_cast<uid_t>(uid);
            }
        }
        pos = eol + 1;
    }
    return 0;
}

bool is_authorized_peer(DaemonState& state, uid_t peer_uid) {
    if (peer_uid == 0) return true;
    if (state.allowed_app_uid > 0 && peer_uid == state.allowed_app_uid) return true;
    uid_t refreshed = resolve_uid_from_packages_list(state.app_pkg);
    if (refreshed > 0) {
        state.allowed_app_uid = refreshed;
        if (peer_uid == refreshed) return true;
    }
    return false;
}

std::vector<pid_t> find_pids_by_cmdline(const std::string& proc_name) {
    std::vector<pid_t> pids;
    DIR* dir = opendir("/proc");
    if (!dir) return pids;
    struct dirent* ent = nullptr;
    while ((ent = readdir(dir)) != nullptr) {
        if (!isdigit(static_cast<unsigned char>(ent->d_name[0]))) continue;
        pid_t pid = static_cast<pid_t>(atoi(ent->d_name));
        if (pid <= 0) continue;
        char path[64];
        snprintf(path, sizeof(path), "/proc/%d/cmdline", pid);
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        char buf[256];
        ssize_t n = read(fd, buf, sizeof(buf) - 1);
        close(fd);
        if (n <= 0) continue;
        buf[n] = '\0';
        if (proc_name == buf) {
            pids.push_back(pid);
        }
    }
    closedir(dir);
    std::sort(pids.begin(), pids.end());
    return pids;
}

bool is_pid_matching(pid_t pid, const std::string& proc_name) {
    if (pid <= 0) return false;
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/cmdline", pid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    char buf[256];
    ssize_t n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return false;
    buf[n] = '\0';
    return proc_name == buf;
}

bool is_pid_stopped(pid_t pid) {
    if (pid <= 0) return false;
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/stat", pid);
    std::string stat_str = read_small_file(path, 1024);
    return stat_str.find(") T ") != std::string::npos;
}

bool is_tcc_service_running(const std::string& stock_pkg) {
    std::string out;
    if (!exec_argv_capture({"dumpsys", "activity", "services", stock_pkg}, &out, 4000)) {
        return false;
    }
    return out.find("TccServices") != std::string::npos;
}

int has_stock_receiver_registered(pid_t pid, const std::string& stock_pkg) {
    std::string out;
    if (!exec_argv_capture({"dumpsys", "activity", "broadcasts"}, &out, 4000)) {
        return -1;
    }
    char needle[256];
    snprintf(needle, sizeof(needle), " %d %s/", pid, stock_pkg.c_str());
    return out.find(needle) != std::string::npos ? 1 : 0;
}

void acquire_broadcast_wakelock(DaemonState& state) {
    if (state.wakelock_held) return;
    // Sysfs wakelock with 1.5s kernel timeout fallback
    std::string val = std::string(kWakeLockName) + " 1500000000";
    if (write_sysfs_string("/sys/power/wake_lock", val)) {
        state.wakelock_held = true;
    }
}

void release_broadcast_wakelock(DaemonState& state) {
    if (!state.wakelock_held) return;
    write_sysfs_string("/sys/power/wake_unlock", kWakeLockName);
    state.wakelock_held = false;
}

bool set_backlight_power(DaemonState& state, int panel_index, bool blanked) {
    if (panel_index != 0 && panel_index != 1) return false;
    char path[64];
    snprintf(path, sizeof(path), "/sys/class/backlight/panel%d-backlight/bl_power", panel_index);
    bool ok = write_sysfs_string(path, blanked ? "1" : "0");
    if (ok) {
        if (panel_index == 0) state.panel0_blanked = blanked;
        else state.panel1_blanked = blanked;
    }
    return ok;
}

bool suppress_stock_assistant(DaemonState& state) {
    if (!is_valid_package_name(state.stock_pkg)) return false;

    state.temp_unfrozen_pid = -1;
    state.temp_unfreeze_deadline_ms = 0;
    release_broadcast_wakelock(state);
    state.cached_stock_pid = -1;
    state.last_verified_windowless_pid = -1;

    std::string service_component = state.stock_pkg + "/.services.TccServices";
    std::string boot_receiver = state.stock_pkg + "/.receivers.BootBroadcastReceiver";

    for (int attempt = 0; attempt < 2; ++attempt) {
        pid_t new_pid = -1;

        exec_argv_capture({"am", "stopservice", "-n", service_component}, nullptr, 3000);
        exec_argv_capture({"pm", "disable", service_component}, nullptr, 3000);
        exec_argv_capture({"pm", "enable", state.stock_pkg}, nullptr, 3000);

        std::vector<pid_t> old_pids = find_pids_by_cmdline(state.stock_pkg);
        for (pid_t old_pid : old_pids) {
            kill(old_pid, SIGKILL);
        }

        int64_t spawn_deadline = elapsed_ms() + kStockSpawnWaitTimeoutMs;
        for (int poll_i = 0; poll_i < 40 && elapsed_ms() < spawn_deadline; ++poll_i) {
            std::vector<pid_t> cur = find_pids_by_cmdline(state.stock_pkg);
            for (pid_t p : cur) {
                if (std::find(old_pids.begin(), old_pids.end(), p) == old_pids.end() && p > 0) {
                    new_pid = p;
                    break;
                }
            }
            if (new_pid > 0) break;
            usleep(static_cast<useconds_t>(kStockPollIntervalMs * 1000));
        }

        if (new_pid > 0) {
            int64_t startup_deadline = elapsed_ms() + kStockStartupWaitTimeoutMs;
            for (int poll_i = 0; poll_i < 40 && elapsed_ms() < startup_deadline; ++poll_i) {
                int reg = has_stock_receiver_registered(new_pid, state.stock_pkg);
                if (reg == 1) {
                    usleep(static_cast<useconds_t>(kStockStartupSettleMs * 1000));
                    break;
                }
                if (reg < 0) {
                    usleep(350 * 1000);
                    break;
                }
                if (!is_pid_matching(new_pid, state.stock_pkg)) break;
                usleep(static_cast<useconds_t>(kStockPollIntervalMs * 1000));
            }
            kill(new_pid, SIGSTOP);
        }

        // Always re-enable package and service on disk immediately
        exec_argv_capture({"pm", "enable", state.stock_pkg}, nullptr, 3000);
        exec_argv_capture({"pm", "enable", service_component}, nullptr, 3000);
        exec_argv_capture({"pm", "enable", boot_receiver}, nullptr, 3000);

        std::vector<pid_t> verify_pids = find_pids_by_cmdline(state.stock_pkg);
        bool single_match = new_pid > 0 && verify_pids.size() == 1 && verify_pids[0] == new_pid;
        if (single_match) {
            if (!is_pid_stopped(new_pid)) {
                kill(new_pid, SIGSTOP);
            }
            if (!is_tcc_service_running(state.stock_pkg)) {
                state.cached_stock_pid = new_pid;
                state.last_verified_windowless_pid = new_pid;
                return true;
            }
        }
    }
    return false;
}

bool set_stock_frozen_for_broadcast(DaemonState& state, bool frozen) {
    pid_t pid = state.cached_stock_pid;
    if (!is_pid_matching(pid, state.stock_pkg)) {
        std::vector<pid_t> pids = find_pids_by_cmdline(state.stock_pkg);
        pid = pids.empty() ? -1 : pids[0];
        state.cached_stock_pid = pid;
    }

    if (frozen) {
        pid_t target = (state.temp_unfrozen_pid > 0) ? state.temp_unfrozen_pid : pid;
        state.temp_unfrozen_pid = -1;
        state.temp_unfreeze_deadline_ms = 0;
        if (target > 0) {
            if (!is_pid_stopped(target)) {
                kill(target, SIGSTOP);
            }
            if (is_tcc_service_running(state.stock_pkg)) {
                LOGW("Stock TccServices detected after broadcast window; re-suppressing");
                suppress_stock_assistant(state);
            }
        }
        release_broadcast_wakelock(state);
        return true;
    }

    if (pid <= 0 || is_tcc_service_running(state.stock_pkg)) {
        return false;
    }
    if (!is_pid_stopped(pid)) {
        return true;
    }
    acquire_broadcast_wakelock(state);
    kill(pid, SIGCONT);
    state.temp_unfrozen_pid = pid;
    int64_t delay_ms = (android_sdk_int() >= 34)
        ? kStockBroadcastModernRefreezeMs
        : kStockBroadcastLegacyRefreezeMs;
    state.temp_unfreeze_deadline_ms = elapsed_ms() + delay_ms;
    return true;
}

bool is_stock_assistant_active(DaemonState& state) {
    pid_t pid = state.cached_stock_pid;
    if (!is_pid_matching(pid, state.stock_pkg)) {
        std::vector<pid_t> pids = find_pids_by_cmdline(state.stock_pkg);
        pid = pids.empty() ? -1 : pids[0];
        state.cached_stock_pid = pid;
    }
    if (pid > 0) {
        if (is_tcc_service_running(state.stock_pkg)) return true;
        if (state.temp_unfrozen_pid == pid) return false;
        return !is_pid_stopped(pid);
    }
    return false;
}

// Check package installation / enabled state on disk (invoked only when control client absent)
enum class PackageState {
    ENABLED,
    DISABLED,
    UNINSTALLED,
};

PackageState query_app_package_state(const std::string& pkg) {
    std::string out;
    if (exec_argv_capture({"pm", "list", "packages", "-e", pkg}, &out, 4000)) {
        std::string needle = "package:" + pkg;
        if (out.find(needle) != std::string::npos) {
            return PackageState::ENABLED;
        }
    }
    std::string all_out;
    if (exec_argv_capture({"pm", "list", "packages", pkg}, &all_out, 4000)) {
        std::string needle = "package:" + pkg;
        if (all_out.find(needle) != std::string::npos) {
            return PackageState::DISABLED;
        }
        return PackageState::UNINSTALLED;
    }
    return resolve_uid_from_packages_list(pkg) > 0 ? PackageState::ENABLED : PackageState::UNINSTALLED;
}

void restore_display_and_stock_assistant(DaemonState& state) {
    LOGI("Restoring display state and stock DualScreenAssistant (%s)", state.stock_pkg.c_str());

    state.temp_unfrozen_pid = -1;
    state.temp_unfreeze_deadline_ms = 0;
    release_broadcast_wakelock(state);

    if (state.blank_via_backlight_sysfs || state.panel0_blanked || state.panel1_blanked) {
        set_backlight_power(state, 0, false);
        set_backlight_power(state, 1, false);
    }

    exec_argv_capture({"settings", "put", "system", "dual_screen_display_mode", "0"}, nullptr, 3000);
    exec_argv_capture({"settings", "put", "system", "enable_system_key_focus_lock", "0"}, nullptr, 3000);
    exec_argv_capture({"settings", "put", "system", "screen_focus_lock", "0"}, nullptr, 3000);
    exec_argv_capture({"setprop", "sys.temp.disabled.touch", "0,0"}, nullptr, 3000);

    if (state.os_theme_active_hint) {
        exec_argv_capture({"cmd", "overlay", "disable", "com.android.shell:os_theme"}, nullptr, 3000);
    }

    if (is_valid_package_name(state.stock_pkg)) {
        std::string service_component = state.stock_pkg + "/.services.TccServices";
        std::string boot_receiver = state.stock_pkg + "/.receivers.BootBroadcastReceiver";
        exec_argv_capture({"pm", "enable", state.stock_pkg}, nullptr, 3000);
        exec_argv_capture({"pm", "enable", service_component}, nullptr, 3000);
        exec_argv_capture({"pm", "enable", boot_receiver}, nullptr, 3000);

        std::vector<pid_t> pids = find_pids_by_cmdline(state.stock_pkg);
        if (!pids.empty()) {
            pid_t first_pid = pids[0];
            if (state.replace_stock_preferred || is_pid_stopped(first_pid)) {
                kill(first_pid, SIGKILL);
                usleep(300 * 1000);
            }
        }
        exec_argv_capture({"am", "startservice", "-n", service_component}, nullptr, 3000);
    }
}

void respawn_assistant_service(const std::string& app_pkg) {
    if (!is_valid_package_name(app_pkg)) return;
    exec_argv_capture({"cmd", "package", "set-stopped-state", app_pkg, "false"}, nullptr, 3000);
    std::string component = app_pkg + "/.service.AssistantForegroundService";
    std::string action = app_pkg + ".action.START";
    exec_argv_capture(
        {"am", "start-foreground-service", "-n", component, "-a", action},
        nullptr,
        4000
    );
}

int get_surfaceflinger_flips(DaemonState& /*state*/) {
    std::string out;
    if (!exec_argv_capture({"service", "call", "SurfaceFlinger", "1013"}, &out, 2000)) {
        return -1;
    }
    size_t pos = out.find("Parcel(");
    if (pos == std::string::npos) return -1;
    pos += 7;
    while (pos < out.size() && isspace(static_cast<unsigned char>(out[pos]))) ++pos;
    if (pos >= out.size()) return -1;
    char* endptr = nullptr;
    unsigned long val = strtoul(out.c_str() + pos, &endptr, 16);
    if (endptr == out.c_str() + pos) return -1;
    return static_cast<int>(static_cast<uint32_t>(val));
}

bool send_response(int fd, uint32_t req_id, int32_t status, const std::vector<uint8_t>& payload) {
    uint32_t header[3] = {
        req_id,
        static_cast<uint32_t>(status),
        static_cast<uint32_t>(payload.size())
    };
    if (!write_exact(fd, header, sizeof(header))) return false;
    if (!payload.empty() && !write_exact(fd, payload.data(), payload.size())) return false;
    return true;
}

void run_stock_monitor_if_needed(DaemonState& state) {
    if (!state.stock_suppression_enabled || !state.replace_stock_preferred || state.control_fd < 0) {
        return;
    }
    if (!state.device_interactive) return;

    int64_t now = elapsed_ms();
    if (now - state.last_stock_monitor_ms < kStockMonitorIntervalMs) return;
    state.last_stock_monitor_ms = now;

    if (state.temp_unfrozen_pid > 0) return;

    // Fast path: check cached PID directly in /proc without spawning dumpsys
    pid_t pid = state.cached_stock_pid;
    if (pid > 0 && pid == state.last_verified_windowless_pid &&
        is_pid_matching(pid, state.stock_pkg) && is_pid_stopped(pid)) {
        return;
    }

    // Slow path: inspect TccServices & proc state
    if (!is_stock_assistant_active(state)) {
        if (pid > 0 && is_pid_stopped(pid)) {
            state.last_verified_windowless_pid = pid;
        }
        return;
    }

    while (!state.recent_resuppress_attempts.empty() &&
           now - state.recent_resuppress_attempts.front() >= kStockResuppressWindowMs) {
        state.recent_resuppress_attempts.pop_front();
    }
    size_t idx = std::min(
        static_cast<size_t>(state.resuppress_failure_streak),
        (sizeof(kStockResuppressBackoffMs) / sizeof(kStockResuppressBackoffMs[0])) - 1
    );
    int64_t backoff_ms = kStockResuppressBackoffMs[idx];
    if (state.last_resuppress_attempt_ms > 0 &&
        now - state.last_resuppress_attempt_ms < backoff_ms) {
        return;
    }

    state.last_resuppress_attempt_ms = now;
    state.recent_resuppress_attempts.push_back(now);
    LOGW("Stock assistant became active (%s); re-suppressing (streak=%d)",
         state.stock_pkg.c_str(), state.resuppress_failure_streak);
    if (suppress_stock_assistant(state)) {
        state.resuppress_failure_streak = 0;
    } else {
        ++state.resuppress_failure_streak;
    }
}

void run_watchdog_tick(DaemonState& state) {
    if (state.control_fd >= 0) {
        state.unregistered_respawn_attempts = 0;
        return;
    }

    int64_t now = elapsed_ms();
    if (!state.client_registered_ever &&
        state.daemon_started_elapsed_ms > 0 &&
        (now - state.daemon_started_elapsed_ms) >= 15000) {
        LOGW("Client app %s never registered within 15s; exiting orphan daemon",
             state.app_pkg.c_str());
        g_should_exit = 1;
        return;
    }

    if (!state.replace_stock_preferred) {
        if (state.client_registered_ever &&
            state.client_disconnected_elapsed_ms > 0 &&
            (now - state.client_disconnected_elapsed_ms) >= kRestartGraceMs) {
            LOGI("App %s disconnected with replaceStockPreferred=false; restoring state and exiting",
                 state.app_pkg.c_str());
            restore_display_and_stock_assistant(state);
            g_should_exit = 1;
        }
        return;
    }

    if (state.client_connected_elapsed_ms > 0 &&
        (now - state.client_connected_elapsed_ms) < kRestartGraceMs) {
        return;
    }
    if (state.client_disconnected_elapsed_ms > 0 &&
        (now - state.client_disconnected_elapsed_ms) < kRestartGraceMs) {
        return;
    }

    PackageState pkg_state = query_app_package_state(state.app_pkg);
    if (pkg_state == PackageState::UNINSTALLED) {
        LOGI("App %s uninstalled; restoring display & stock assistant", state.app_pkg.c_str());
        restore_display_and_stock_assistant(state);
        g_should_exit = 1;
        return;
    }
    if (pkg_state == PackageState::DISABLED) {
        LOGI("App %s disabled; restoring display & stock assistant", state.app_pkg.c_str());
        restore_display_and_stock_assistant(state);
        g_should_exit = 1;
        return;
    }

    if (!state.client_registered_ever) {
        if (state.unregistered_respawn_attempts >= kMaxUnregisteredRespawnAttempts) {
            LOGE("Unregistered app %s never connected after %d attempts; restoring stock",
                 state.app_pkg.c_str(), state.unregistered_respawn_attempts);
            restore_display_and_stock_assistant(state);
            g_should_exit = 1;
            return;
        }
    }

    if (state.rapid_crash_count >= kMaxRapidCrashes ||
        state.unregistered_respawn_attempts >= kMaxUnregisteredRespawnAttempts) {
        LOGE("App %s tripped respawn circuit breaker; restoring stock", state.app_pkg.c_str());
        restore_display_and_stock_assistant(state);
        g_should_exit = 1;
        return;
    }

    while (!state.recent_sleep_respawns.empty() &&
           (now - state.recent_sleep_respawns.front()) >= kRespawnSleepWindowMs) {
        state.recent_sleep_respawns.pop_front();
    }

    if (!state.device_interactive) {
        if (state.recent_sleep_respawns.size() >= kMaxSleepRespawnsPerWindow) {
            if (!state.sleep_respawn_paused) {
                state.sleep_respawn_paused = true;
                LOGW("Pausing sleep respawn after %zu attempts in window",
                     state.recent_sleep_respawns.size());
            }
            return;
        }
        state.sleep_respawn_paused = false;
    } else {
        state.sleep_respawn_paused = false;
    }

    bool should_respawn = false;
    if (state.device_interactive || state.recent_sleep_respawns.empty()) {
        should_respawn = state.last_respawn_attempt_ms == 0 ||
                         (now - state.last_respawn_attempt_ms) >= kRespawnRetryIntervalMs;
    } else {
        size_t idx = std::min(
            state.recent_sleep_respawns.size() - 1,
            (sizeof(kSleepRespawnBackoffMs) / sizeof(kSleepRespawnBackoffMs[0])) - 1
        );
        int64_t backoff_ms = kSleepRespawnBackoffMs[idx];
        int64_t last_sleep = std::max(state.last_respawn_attempt_ms, state.recent_sleep_respawns.back());
        should_respawn = (now - last_sleep) >= backoff_ms;
    }

    if (should_respawn) {
        state.last_respawn_attempt_ms = now;
        ++state.unregistered_respawn_attempts;
        if (!state.device_interactive) {
            state.recent_sleep_respawns.push_back(now);
        }
        LOGI("Respawning %s/.service.AssistantForegroundService (attempt=%d rapid=%d interactive=%d)",
             state.app_pkg.c_str(),
             state.unregistered_respawn_attempts,
             state.rapid_crash_count,
             state.device_interactive ? 1 : 0);
        respawn_assistant_service(state.app_pkg);
    }
}

void handle_rpc_request(
    DaemonState& state,
    int client_fd,
    uint32_t op,
    uint32_t req_id,
    const std::vector<uint8_t>& payload
) {
    ByteReader reader(payload);
    ByteWriter reply;
    int32_t status = STATUS_OK;

    switch (op) {
        case OP_PING: {
            reply.write_i32(static_cast<int32_t>(kProtocolVersion));
            reply.write_i32(static_cast<int32_t>(getpid()));
            break;
        }
        case OP_REGISTER_CLIENT: {
            std::string app_pkg;
            std::string stock_pkg;
            uint8_t replace_stock = 0;
            uint8_t blank_sysfs = 0;
            uint8_t os_theme_hint = 0;
            if (!reader.read_string(&app_pkg) ||
                !reader.read_string(&stock_pkg) ||
                !reader.read_u8(&replace_stock) ||
                !reader.read_u8(&blank_sysfs) ||
                !reader.read_u8(&os_theme_hint)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            if (is_valid_package_name(app_pkg)) state.app_pkg = app_pkg;
            if (is_valid_package_name(stock_pkg)) state.stock_pkg = stock_pkg;
            state.replace_stock_preferred = (replace_stock != 0);
            state.blank_via_backlight_sysfs = (blank_sysfs != 0);
            state.os_theme_active_hint = (os_theme_hint != 0);

            if (state.control_fd >= 0 && state.control_fd != client_fd) {
                state.superseded_control_fd = state.control_fd;
            }
            state.control_fd = client_fd;
            state.client_registered_ever = true;
            state.client_connected_elapsed_ms = elapsed_ms();
            state.client_disconnected_elapsed_ms = 0;
            state.unregistered_respawn_attempts = 0;
            state.rapid_crash_count = 0;
            state.sleep_respawn_paused = false;
            reply.write_i32(static_cast<int32_t>(kProtocolVersion));
            break;
        }
        case OP_UPDATE_WATCHDOG_STATE: {
            uint8_t replace_stock = 0;
            uint8_t os_theme_hint = 0;
            if (!reader.read_u8(&replace_stock) || !reader.read_u8(&os_theme_hint)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            state.replace_stock_preferred = (replace_stock != 0);
            state.os_theme_active_hint = (os_theme_hint != 0);
            break;
        }
        case OP_SET_DEVICE_INTERACTIVE: {
            uint8_t interactive = 1;
            if (!reader.read_u8(&interactive)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            bool prev = state.device_interactive;
            state.device_interactive = (interactive != 0);
            if (!prev && state.device_interactive) {
                state.sleep_respawn_paused = false;
                state.recent_sleep_respawns.clear();
            }
            break;
        }
        case OP_READ_FILE: {
            std::string path;
            if (!reader.read_string(&path)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            std::string content;
            if (path.find("..") == std::string::npos &&
                (path.rfind("/sys/", 0) == 0 || path == "/proc/stat")) {
                char resolved[PATH_MAX] = {};
                if (realpath(path.c_str(), resolved) != nullptr) {
                    std::string canon(resolved);
                    if (canon.rfind("/sys/", 0) == 0 || canon == "/proc/stat") {
                        content = trim_copy(read_small_file(canon.c_str(), 65536));
                    }
                }
            }
            reply.write_string(content);
            break;
        }
        case OP_GET_SYSTEM_PROP: {
            std::string key;
            std::string def_val;
            if (!reader.read_string(&key) || !reader.read_string(&def_val)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            char buf[PROP_VALUE_MAX] = {};
            int len = key.empty() ? 0 : __system_property_get(key.c_str(), buf);
            reply.write_string(len > 0 ? std::string(buf) : def_val);
            break;
        }
        case OP_SET_SYSTEM_PROP: {
            std::string key;
            std::string val;
            if (!reader.read_string(&key) || !reader.read_string(&val)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            if (key == "sys.temp.disabled.touch") {
                exec_argv_capture({"setprop", key, val}, nullptr, 2000);
            } else {
                status = STATUS_ERR_FORBIDDEN;
            }
            break;
        }
        case OP_SET_BACKLIGHT_POWER: {
            int32_t panel_index = -1;
            uint8_t blanked = 0;
            if (!reader.read_i32(&panel_index) || !reader.read_u8(&blanked)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            bool ok = set_backlight_power(state, panel_index, blanked != 0);
            reply.write_u8(ok ? 1 : 0);
            break;
        }
        case OP_PUT_SYSTEM_SETTING: {
            std::string ns;
            std::string key;
            std::string val;
            if (!reader.read_string(&ns) ||
                !reader.read_string(&key) ||
                !reader.read_string(&val)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            if ((ns != "system" && ns != "secure" && ns != "global") ||
                !is_valid_setting_key(key)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            exec_argv_capture({"settings", "put", ns, key, val}, nullptr, 3000);
            break;
        }
        case OP_SET_STOCK_SUPPRESSION_ACTIVE: {
            uint8_t active = 0;
            if (!reader.read_u8(&active)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            state.stock_suppression_enabled = (active != 0);
            if (!state.stock_suppression_enabled) {
                state.temp_unfrozen_pid = -1;
                state.temp_unfreeze_deadline_ms = 0;
                release_broadcast_wakelock(state);
            }
            break;
        }
        case OP_IS_STOCK_ASSISTANT_ACTIVE: {
            reply.write_u8(is_stock_assistant_active(state) ? 1 : 0);
            break;
        }
        case OP_SUPPRESS_STOCK_ASSISTANT: {
            bool ok = suppress_stock_assistant(state);
            if (ok) {
                state.stock_suppression_enabled = true;
                state.resuppress_failure_streak = 0;
            }
            reply.write_u8(ok ? 1 : 0);
            break;
        }
        case OP_SET_STOCK_FROZEN_FOR_BROADCAST: {
            uint8_t frozen = 1;
            if (!reader.read_u8(&frozen)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            bool ok = set_stock_frozen_for_broadcast(state, frozen != 0);
            reply.write_u8(ok ? 1 : 0);
            break;
        }
        case OP_FORCE_STOP_PACKAGE: {
            std::string pkg;
            if (!reader.read_string(&pkg)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            if (!is_valid_package_name(pkg)) {
                status = STATUS_ERR_BAD_REQUEST;
                break;
            }
            exec_argv_capture({"am", "force-stop", pkg}, nullptr, 3000);
            break;
        }
        case OP_LOCK_SCREEN: {
            exec_argv_capture({"input", "keyevent", "223"}, nullptr, 2000);
            break;
        }
        case OP_GET_SF_FLIPS: {
            reply.write_i32(get_surfaceflinger_flips(state));
            break;
        }
        case OP_GET_DIAGNOSTICS: {
            reply.write_i32(static_cast<int32_t>(getpid()));
            reply.write_i32(static_cast<int32_t>(state.cached_stock_pid));
            reply.write_u8(state.stock_suppression_enabled ? 1 : 0);
            reply.write_u8(state.device_interactive ? 1 : 0);
            break;
        }
        case OP_SHUTDOWN: {
            send_response(client_fd, req_id, STATUS_OK, reply.data());
            g_should_exit = 1;
            return;
        }
        default:
            status = STATUS_ERR_UNKNOWN_OP;
            break;
    }

    send_response(client_fd, req_id, status, reply.data());
}

int create_abstract_server_socket(const char* name) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC | SOCK_NONBLOCK, 0);
    if (fd < 0) return -1;

    struct sockaddr_un addr {};
    addr.sun_family = AF_UNIX;
    size_t name_len = strlen(name);
    if (1 + name_len > sizeof(addr.sun_path)) {
        close(fd);
        return -1;
    }
    addr.sun_path[0] = '\0';
    memcpy(addr.sun_path + 1, name, name_len);
    socklen_t addr_len = static_cast<socklen_t>(offsetof(struct sockaddr_un, sun_path) + 1 + name_len);

    if (bind(fd, reinterpret_cast<struct sockaddr*>(&addr), addr_len) != 0) {
        close(fd);
        return -1;
    }
    if (listen(fd, 8) != 0) {
        close(fd);
        return -1;
    }
    return fd;
}

int compute_poll_timeout_ms(const DaemonState& state) {
    int64_t timeout = -1;
    int64_t now = elapsed_ms();

    if (state.temp_unfreeze_deadline_ms > 0) {
        int64_t rem = std::max<int64_t>(0, state.temp_unfreeze_deadline_ms - now);
        timeout = (timeout < 0) ? rem : std::min(timeout, rem);
    }

    if (state.control_fd < 0) {
        int64_t wd = (!state.replace_stock_preferred || state.device_interactive)
            ? kWatchdogPollIntervalMs
            : (state.sleep_respawn_paused
                ? kWatchdogSleepPausedPollIntervalMs
                : kWatchdogSleepPollIntervalMs);
        timeout = (timeout < 0) ? wd : std::min(timeout, wd);
    } else if (state.stock_suppression_enabled && state.replace_stock_preferred && state.device_interactive) {
        int64_t since_mon = now - state.last_stock_monitor_ms;
        int64_t rem = std::max<int64_t>(50, kStockMonitorIntervalMs - since_mon);
        timeout = (timeout < 0) ? rem : std::min(timeout, rem);
    }
    // Note: when control_fd >= 0 and device_interactive == false (and no refreeze timer),
    // timeout stays -1 -> zero wakeups during deep sleep!
    return static_cast<int>(timeout);
}

void on_control_disconnected(DaemonState& state) {
    int64_t now = elapsed_ms();
    int64_t uptime = (state.client_connected_elapsed_ms > 0)
        ? (now - state.client_connected_elapsed_ms)
        : kRapidCrashUptimeThresholdMs;
    if (uptime < kRapidCrashUptimeThresholdMs) {
        ++state.rapid_crash_count;
    } else {
        state.rapid_crash_count = 0;
    }
    state.client_disconnected_elapsed_ms = now;
    state.control_fd = -1;
    LOGW("App client disconnected (uptime=%lldms, rapidCrashCount=%d)",
         static_cast<long long>(uptime), state.rapid_crash_count);
}

}  // namespace

int main(int argc, char** argv) {
    signal(SIGPIPE, SIG_IGN);
    signal(SIGTERM, handle_signal);
    signal(SIGINT, handle_signal);
    prctl(PR_SET_NAME, "bdsa_helper", 0, 0, 0);

    DaemonState state;
    state.daemon_started_elapsed_ms = elapsed_ms();
    for (int i = 1; i < argc; ++i) {
        if (strncmp(argv[i], "--app-pkg=", 10) == 0) {
            std::string pkg(argv[i] + 10);
            if (is_valid_package_name(pkg)) state.app_pkg = pkg;
        } else if (strncmp(argv[i], "--app-uid=", 10) == 0) {
            unsigned long u = strtoul(argv[i] + 10, nullptr, 10);
            if (u > 0) state.allowed_app_uid = static_cast<uid_t>(u);
        } else if (strncmp(argv[i], "--stock-pkg=", 12) == 0) {
            std::string pkg(argv[i] + 12);
            if (is_valid_package_name(pkg)) state.stock_pkg = pkg;
        }
    }

    if (state.allowed_app_uid == 0) {
        state.allowed_app_uid = resolve_uid_from_packages_list(state.app_pkg);
    }

    // Refuse duplicate start if another daemon is already listening on the abstract socket
    int server_fd = create_abstract_server_socket(kSocketName);
    if (server_fd < 0) {
        LOGW("Failed to bind abstract socket %s (errno=%d); exiting", kSocketName, errno);
        return (errno == EADDRINUSE) ? 0 : 1;
    }

    LOGI("Native daemon started (pid=%d uid=%u allowedUid=%u appPkg=%s)",
         getpid(), getuid(), state.allowed_app_uid, state.app_pkg.c_str());

    std::vector<int> client_fds;
    while (!g_should_exit) {
        int64_t now = elapsed_ms();
        if (state.temp_unfreeze_deadline_ms > 0 && now >= state.temp_unfreeze_deadline_ms) {
            set_stock_frozen_for_broadcast(state, true);
        }

        run_stock_monitor_if_needed(state);
        run_watchdog_tick(state);
        if (g_should_exit) break;

        std::vector<struct pollfd> pfds;
        pfds.reserve(1 + client_fds.size());
        pfds.push_back({server_fd, POLLIN, 0});
        for (int fd : client_fds) {
            pfds.push_back({fd, POLLIN, 0});
        }

        int timeout_ms = compute_poll_timeout_ms(state);
        int pr = poll(pfds.data(), pfds.size(), timeout_ms);
        if (pr < 0) {
            if (errno == EINTR) continue;
            break;
        }

        if ((pfds[0].revents & POLLIN) != 0) {
            while (true) {
                int cfd = accept4(server_fd, nullptr, nullptr, SOCK_CLOEXEC);
                if (cfd < 0) break;
                struct ucred cred {};
                socklen_t cred_len = sizeof(cred);
                if (getsockopt(cfd, SOL_SOCKET, SO_PEERCRED, &cred, &cred_len) != 0 ||
                    !is_authorized_peer(state, cred.uid)) {
                    LOGW("Rejected unauthorized peer uid=%u", cred.uid);
                    close(cfd);
                    continue;
                }
                client_fds.push_back(cfd);
            }
        }

        std::vector<int> to_close;
        for (size_t i = 0; i < client_fds.size(); ++i) {
            int cfd = client_fds[i];
            if (cfd == state.superseded_control_fd) continue;
            short revents = (i + 1 < pfds.size()) ? pfds[i + 1].revents : 0;
            if ((revents & (POLLIN | POLLHUP | POLLERR)) == 0) continue;

            uint32_t hdr[3] = {};
            if (!read_exact(cfd, hdr, sizeof(hdr))) {
                to_close.push_back(cfd);
                continue;
            }
            uint32_t op = hdr[0];
            uint32_t req_id = hdr[1];
            uint32_t plen = hdr[2];
            if (plen > kMaxPayloadBytes) {
                send_response(cfd, req_id, STATUS_ERR_BAD_REQUEST, {});
                to_close.push_back(cfd);
                continue;
            }
            std::vector<uint8_t> payload(plen);
            if (plen > 0 && !read_exact(cfd, payload.data(), plen)) {
                to_close.push_back(cfd);
                continue;
            }
            handle_rpc_request(state, cfd, op, req_id, payload);
        }

        if (state.superseded_control_fd >= 0) {
            int old_ctrl = state.superseded_control_fd;
            state.superseded_control_fd = -1;
            close(old_ctrl);
            client_fds.erase(std::remove(client_fds.begin(), client_fds.end(), old_ctrl), client_fds.end());
        }

        for (int cfd : to_close) {
            if (cfd == state.control_fd) {
                on_control_disconnected(state);
            }
            close(cfd);
            client_fds.erase(std::remove(client_fds.begin(), client_fds.end(), cfd), client_fds.end());
        }
    }

    for (int cfd : client_fds) close(cfd);
    close(server_fd);
    release_broadcast_wakelock(state);
    LOGI("Native daemon exiting");
    return 0;
}
