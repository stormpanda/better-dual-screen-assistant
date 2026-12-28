<p align="center">
  <img src="docs/assets/showcase.png" alt="Better Dual Screen Assistant Showcase" />
</p>

# Better Dual Screen Assistant

[English](README.md) | [繁體中文 (台灣)](README.zh-TW.md)

**Better Dual Screen Assistant**（`com.stormpanda.betterdualscreenassistant`）是一款可直接取代並大幅強化雙螢幕掌機內建系統 `DualScreenAssistant`（`com.odin.dualscreen.assistant` / `com.retroidpocket.dualscreen.assistant`）的使用者可安裝強化版助理，支援 **AYN Thor**（`kalama` / Snapdragon 8 Gen 2，Android 13）與 **Retroid Pocket Duo**（`sun` / `CQ7790S`，Android 16）。

它在完整保留原廠 1:1 視覺與功能體驗的同時，進一步加入可自由切換的 **AYN Smooth** 與 **Retroid Pixel** 雙風格介面、以手把操作優先的**上螢幕專屬設定 App**、**可自訂與重新排序的快捷開關方塊**、**多國語言支援**（英文、繁體中文、簡體中文、俄文與韓文）、**硬體加速雙螢幕與遊戲內錄音錄影**、**精準單一遊戲 FPS 計數器**、**上下螢幕任務互換**、**搖桿 RGB LED 亮度控制**、**Megingiard 主題色票與即時同步**、**Android 13–16 Monet 系統主題注入**、**App 內更新檢查與 Obtainium 整合**、**零 SDK 第三方外掛 API**，以及支援 Direct Boot、常駐守護與自動卸載復原的**微秒級 `UID 0` Binder 輔助背景程式**。

<p>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/stormpanda/better-dual-screen-assistant">
    <img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54" />
  </a>
</p>

---

## 支援裝置

| 裝置 | SoC 與韌體 | 上螢幕 | 下螢幕 | 取代之原廠套件 | 預設介面風格 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **[AYN Thor](docs/devices/AYN_THOR.md)** | Snapdragon 8 Gen 2 (`kalama`), Android 13 (`SDK 33`) | `displayId = 0` (`1920 × 1080`, `16:9` 120 Hz AMOLED) | `displayId = 4` (`1240 × 1080`, 120 Hz AMOLED, OLED 層熄屏) | `com.odin.dualscreen.assistant`（實體 **AYN** 鍵） | **AYN Smooth** |
| **[Retroid Pocket Duo](docs/devices/RETROID_POCKET_DUO.md)** | Moorechip `CQ7790S` (`sun` / Adreno 722), Android 16 (`SDK 36`) | `displayId = 0` (`1920 × 1080`, `16:9` 120 Hz) | `displayId = 2` (`1280 × 960`, `4:3` 120 Hz, `bl_power` 背光熄屏) | `com.retroidpocket.dualscreen.assistant`（實體 **Dual Screen** 鍵） | **Retroid Pixel** |

- **跨裝置雙介面風格**：兩種裝置在所有配色主題下皆可自由切換 **AYN Smooth** 與 **Retroid Pixel**（內含 50+ 像素向量圖示、斜角像素幾何、內建支援西里爾字母字形的像素字型，以及可選的 **提升 Retroid 易讀性** 字級放大）。
- **硬體自動適配**：`DeviceProfile` 會自動適配顯示器 ID、SurfaceFlinger 實體埠、核心 `panel{0,1}-backlight/bl_power` 與 OLED 熄屏機制、`IOverviewProxy`／`ILauncherProxy` 下螢幕最近任務、各廠牌按鍵映射 IPC（`com.odin.mapping`／`com.rp.mapping`）、控制器風格標籤（*Odin* vs. *Retro*），以及裝置專屬功能（如 AYN Thor 的搖桿 RGB *LED 燈光*與*首頁鎖定*）。

---

## 完整文件索引

完整功能與技術文件請見 [`docs/`](docs/) 目錄：

| 文件 | 說明範圍 |
| :--- | :--- |
| **[Security & Privacy Overview](docs/SECURITY.md)** | 安全性與隱私對照摘要（對比原廠 `DualScreenAssistant`）、`PServerBinder` 與 `PrivilegedHelperMain` 說明、權限拆解與自動卸載復原保證。 |
| **[Functional Specification](docs/FUNCTIONAL_SPECIFICATION.md)** | 實體助理鍵狀態機、下螢幕浮動頁籤（**模式**與**設定**）、所有**快捷開關方塊**、對話框、即時硬體監控與上螢幕**專屬設定 App**（`MainActivity`）完整指南。 |
| **[Technical Architecture](docs/TECHNICAL_ARCHITECTURE.md)** | 3 層特權執行模型（`PrivilegedBridge` → `PrivilegedHelperMain` `UID 0` 背景程式 → `PServerBinder`）、原廠 `DualScreenAssistant` 暫時靜默、常駐服務監控與卸載復原看門狗，以及 AYN Thor（`displayId = 4`）與 Retroid Pocket Duo（`displayId = 2`）多顯示視窗架構深入解析。 |
| **[System Integration & Hardware Reference](docs/SYSTEM_INTEGRATION_REFERENCE.md)** | 所有 `Settings.System`/`Global`/`Secure` 鍵值、`SharedPreferences`（`better_dsa_prefs`）、系統屬性（`sys.temp.disabled.touch`、`sys.light.curr.is.show`）、廠商 Binder 服務（`IFanControlProvider`、`IOverviewProxy`、`ILauncherProxy`、`IMappingService`）、sysfs 監測路徑與 `FabricatedOverlay` Monet 鍵值完整參考表。 |
| **[AYN Thor Hardware Reference](docs/devices/AYN_THOR.md)** | 完整硬體、AMOLED 多顯示（`displayId = 0` 與 `4`）、DDIC TE 時脈比、OLED 熄屏、散熱／風扇／RGB sysfs、Binder IPC 與 `DeviceProfile.AYN_THOR` 規格。 |
| **[Retroid Pocket Duo Hardware Reference](docs/devices/RETROID_POCKET_DUO.md)** | 完整硬體、Android 16（`SDK 36`）、`4:3` 副螢幕（`displayId = 2`）、`bl_power` 背光熄屏、`CQ7790S` 散熱／sysfs、`ILauncherProxy`／`com.rp.*` IPC 與 `DeviceProfile.RETROID_POCKET_DUO` 規格。 |
| **[Device Hardware Profile Template](docs/devices/DEVICE_PROFILE_TEMPLATE.md)** | 未來納入新雙螢幕掌機的 10 段標準化硬體與韌體文件範本（含唯讀 ADB 探索指令）。 |
| **[UI Architecture, Custom Widgets & Theming](docs/UI_AND_THEMING.md)** | 標準 `720dp` `OverlayViewport` + `TccLookSpec`（`AYN Smooth` 與 `Retroid Pixel`）規格、自訂非 Material Canvas 元件（`HorizontalSlidingBar`、`HardwareRingGauge`、`FrameRatePanelCard`、`BatteryIconCanvas`）、`AppThemeOption` 主題色票與內嵌 `com.stormpanda.megingiard` 手把設計系統。 |
| **[Third-Party Plugin API](docs/PLUGIN_API.md)** | 零 SDK API（v1），讓第三方 Android App 透過 Manifest／XML 探索、廣播與 `ContentProvider` IPC 新增自訂快捷開關方塊、即時碼表與原生浮動面板選單。參考範例專案：[bdsa-plugin-api-demo](https://github.com/stormpanda/bdsa-plugin-api-demo)。 |
| **[Broadcast Intents Reference](docs/BROADCAST_INTENTS.md)** | 供 Key Mapper、Tasker、MacroDroid 與 ADB 使用的選擇加入式外部自動化廣播指令參考，涵蓋全部 11 項白名單動作（截圖、錄影、顯示模式、上下螢幕互換、浮動面板控制、最近使用的應用程式、分螢幕亮度、手把模式、扳機模式、滑鼠模式與麥克風）、參數、安全模型與設定範例。 |
| **[Build, Release & Developer Guide](docs/BUILD_AND_RELEASE.md)** | Keystore 簽署（`local.properties`）、Debug 編譯（`scripts/debug.sh`）、Release git-flow 自動化（`scripts/release.sh`）、SHA-256 驗證（`scripts/generate_checksum.sh`）與 ADB 檢查指令。 |
| **[Contributing Guidelines](CONTRIBUTING.md)** | 貢獻政策（`pr-welcome` 門檻 PR、Issue 規範、Plugin API 替代方案）、雙裝置硬體規範、程式碼慣例與授權合規說明。 |
| **[Agent Guidelines](AGENTS.md)** | 供 AI 寫程式代理協作時參考的核心背景、架構規範、硬體特性與工作流規則。 |

---

## 核心功能亮點

### 1. 下螢幕智慧助理浮動面板（AYN Thor `displayId = 4` `1240 × 1080` • Retroid Pocket Duo `displayId = 2` `1280 × 960`）
- **模式頁籤（Mode，`Tab 0`）**：
  - **螢幕模式控制**：在**雙螢幕顯示**（`0`）、**僅顯示上螢幕**（`1`）與**僅顯示下螢幕**（`2`）之間切換（熄屏時完整覆蓋狀態列與手勢列），並提供一鍵**上下螢幕任務互換**按鈕。
  - **亮度滑桿**：聯動**雙螢幕**、**上螢幕**、**下螢幕**（拖曳時零延遲硬體 `setTemporaryBrightness`，並同步外部系統快捷設定滑桿），以及選用的**搖桿 LED 亮度**滑桿（AYN Thor 上可調 `0%–100%`）。
  - **音量滑桿**：聯動**雙螢幕**、**上螢幕**（`STREAM_MUSIC`）與**下螢幕**（`secondary_screen_volume_level`）。
- **設定頁籤（Settings，`Tab 1`）**：
  - **刷新率面板與精準遊戲 FPS**：一鍵切換 **`60 HZ MODE` / `120 HZ MODE`**，搭配**精準遊戲 FPS 計數器**測量真實前景遊戲／App 幀率（Android 14–16 使用 `ITaskFpsCallback` 及依 AYN Thor AMOLED DDIC TE 時脈校準的逐層 `SurfaceFlinger` 時間戳記），並可隨時切回原廠全域 `SurfaceFlinger` 計數器。
  - **可自訂快捷開關方塊**（`2 × 4` 分頁網格，支援觸控滑動或 **`L1` / `R1`** 肩鍵切換，並可選擇**記住上次開啟的頁籤**與**記住上次快捷切換面板**）：
    - **原廠功能開關（預設啟用）**：*按鍵焦點鎖定*（切換螢幕模式時保留 `HOME`/`BACK` 焦點鎖定）、*效能模式*、*風扇控制*（關閉／安靜／智慧／競技／自訂 `35%–100%`）、*清理記憶體*、*手把模式*（停用／Xbox／Odin 或 Retro）、*充電分離（旁路充電）*、*震動*、*LED 燈光*（AYN Thor）、*強制橫屏*與*主題模式*。
    - **Android 系統開關（選用）**：*Wi-Fi*、*藍牙*、*勿擾模式*、*飛航模式*與*螢幕投放*（閒置時於上螢幕開啟 Android 無線投放設定，連線中可一鍵中斷 Chromecast／Miracast 工作階段）。
    - **實用工具（選用）**：*防誤觸鎖定*、*螢幕截圖*（上／下／雙螢幕儲存至 `/sdcard/Pictures/Screenshots`，支援可自訂的一鍵預設截圖螢幕與長按選擇「設為預設」）、*螢幕錄影*（硬體 `MediaCodec` H.264 + `48 kHz` AAC 錄製上螢幕、下螢幕或 OpenGL ES GPU 合成**雙螢幕** `30`/`60 FPS`，支援特權**遊戲內錄音**迴圈＋**麥克風**混音，儲存至 `/sdcard/Movies/ScreenRecordings`）、*扳機模式*（類比／數位／雙模）、*80% 充電上限*、*滑鼠模式*、*按鍵映射*、*保持螢幕常亮*、*首頁鎖定*（AYN Thor）、*清理所有任務*，以及 *ClusterTune*（若已安裝 `com.aure.clustertune`，可於上螢幕開啟設定檔選單）。
    - **第三方外掛方塊（選用）**：可安裝基於 [Plugin API](docs/PLUGIN_API.md) 打造的獨立社群外掛（免 SDK 與背景服務），新增自訂開關、動態標籤／計時器與原生浮動選單對話框；運作範例請見 [bdsa-plugin-api-demo](https://github.com/stormpanda/bdsa-plugin-api-demo)。
  - **即時硬體監測面板**：即時顯示 **SoC 溫度**（支援動態溫度變色，並可在設定或直接點擊 `TEMP` 讀數切換 **`°C` / `°F`**）、**風扇轉速 %**（`IFanControlProvider`），以及 4 組 `270°` 動態圓形環狀儀表：**CPU 頻率**（可設為**硬體最大值**或目前**效能模式上限**）、**GPU 頻率**（`kgsl-3d0`）、**電池功耗**（`-20W..+25W`）與 **RAM 用量**。
- **頂部狀態列、底部導覽列與特權視窗層級**：
  - 狀態列包含即時時鐘（點擊可清理記憶體）、錄影中的互動式**計時／停止膠囊按鈕**、藍牙指示燈、即時網路下載速度（`KB/S` / `MB/S`）、Wi-Fi 訊號格與附充電閃電圖示的自訂電池圖示。
  - 底部導覽列包含**模式**、選用的**任務**（透過 `IOverviewProxy`／`ILauncherProxy` 開啟下螢幕最近任務；可透過 *在浮動面板顯示任務按鈕* 開關）、**設定**與選用的**編輯**（在保持浮動面板開啟的同時於上螢幕啟動專屬設定 App）。
  - 採用特權視窗類型 `2021` 繪製，確保 Android 的 `HIDE_NON_SYSTEM_OVERLAY_WINDOWS` 安全旗標（檔案、設定、權限視窗）不會隱藏助理或喚醒已關閉的螢幕，並與廠商 `GameAssistant` 側滑手勢和平共存。

### 2. 上螢幕專屬設定 App（`MainActivity` 於 `displayId = 0`）
- **手把優先雙欄介面**：支援 **十字鍵／左搖桿**導覽、**`L1` / `R1`** 切換分類、**`L2` 微調修飾鍵**調整滑桿，並可在下螢幕（`displayId = 4` / `2`）即時預覽所有變更；退出時會從最近任務排除並自動結束以節省背景記憶體。
- **視覺化快捷開關排序**：精簡的互動式 `2 × 4` 分頁預覽，同時支援觸控點擊移動與手把抓取移動（`A` 抓取、十字鍵/`L1`/`R1` 即時移動、`B` 放下），並可依分類管理開關顯示與隱藏。
- **跨裝置雙介面風格、豐富主題與 Android 13–16 Monet 注入**：
  - **浮動面板介面風格**：可在任何配色下自由選擇 `自動`、**AYN Smooth** 與 **Retroid Pixel**，並提供 **提升 Retroid 易讀性** 放大像素字級。
  - **主題色票**：支援**原廠風格**（`跟隨系統`、`淺色`、`深色`）、**內建自訂色票**（含可自訂強調色與 **HSV 自訂調色盤**的深色／OLED 色票，以及精選固定主題配色）或**與 Megingiard 同步**（裝置已安裝 Megingiard 時自動顯示）。
  - **將主題色彩注入系統 OS**：生成 221 色 Android 13–16 動態語意 Monet `FabricatedOverlay` 組合（保留完整快捷設定強調色飽和度），統一美化 Android SystemUI、快捷設定、通知、系統設定與 Material You 應用程式。
- **多語系、外掛、更新與授權**：
  - **App 內語言切換**：透過 Android `LocaleManager` 直接在一般設定切換 `跟隨系統`、`English`、`繁體中文 (台灣)`、`简体中文`、`Русский` 與 `한국어`。
  - **外掛分類頁**：檢視已安裝的第三方 BDSA 外掛、檢查 API 相容性、重新掃描套件、開啟外掛設定頁面或跳轉至 Android 應用程式資訊。
  - **更新頁籤**：每 24 小時自動檢查 GitHub Release（附 App 內更新橫幅）、手動**檢查更新**，以及一鍵**加入 Obtainium** 深層連結設定。
  - **晉升為管理者**：一般設定中的選用彩蛋開關（*"干得好，小幫手！你升職了！"*），可將啟動器與介面中的 App 名稱改為 **Better Dual Screen Manager**。
  - **App 內授權與除錯診斷**：可用手把捲動檢視 App 授權與內附字型／函式庫聲明，並在 Debug 建置版提供**即時系統診斷**頁籤，查看 `PrivilegedHelperMain (UID 0)`、`PServerBinder`、原廠 `DualScreenAssistant` 靜默狀態與 Megingiard IPC 並一鍵重新連線。

### 3. Direct Boot、無痕靜默原廠助理與自動卸載復原
- **支援 Direct Boot**：於 `LOCKED_BOOT_COMPLETED` 自動啟動並採用裝置加密儲存（`DirectBootPrefs`），確保開機尚未解鎖螢幕前即可立即使用實體按鍵、螢幕模式與個人偏好。
- **零痕跡原廠靜默**：透過記憶體層（`SIGSTOP`）凍結常駐的原廠 `com.odin.dualscreen.assistant`／`com.retroidpocket.dualscreen.assistant`，不在磁碟留下任何停用套件或 `TccServices` 殘留。
- **常駐守護與自動復原**：運作期間由 `PrivilegedHelperMain`（`UID 0`）監控並在遭到清理或 `force-stop` 時立即重啟 `AssistantForegroundService`。若 **Better Dual Screen Assistant** 被**解除安裝**、**停用（`pm disable`）**或取消勾選*取代原廠助理*，看門狗會自動點亮雙螢幕（含 Retroid Pocket Duo 核心 `bl_power`）、恢復亮度與觸控（`sys.temp.disabled.touch = "0,0"`）、移除注入的系統主題覆蓋層，並喚醒重啟原廠 `DualScreenAssistant`。

---

## 快速開始（編譯與安裝）

請確認您的 AYN Thor 或 Retroid Pocket Duo 已開啟 USB 偵錯並連線（`adb devices`）：

```bash
# 單步編譯並安裝 Debug APK：
./scripts/debug.sh build-install

# 或編譯並安裝最佳化混淆版 Release APK：
./scripts/release.sh build-install

# 透過 ADB 立即啟動前景服務：
adb shell am start-foreground-service \
  -n com.stormpanda.betterdualscreenassistant/.service.AssistantForegroundService
```

Keystore 設定、發布分支自動化與排錯指令請參閱 [`docs/BUILD_AND_RELEASE.md`](docs/BUILD_AND_RELEASE.md)。

---

## 授權協議

Better Dual Screen Assistant 為專有原始碼公開專案，採用自訂 **Better Dual Screen Assistant Source-Available License (Version 1.1)** 授權條款：

- **原始碼與二進位檔**：僅允許您基於**個人非商業用途**檢視原始碼、編譯與執行本應用程式。
- **第三方外掛**：整合 [Plugin API](docs/PLUGIN_API.md) 的獨立第三方外掛必須完全免費且非商業使用（允許不設門檻的自由贊助）、公開原始碼供使用者檢視，並連結回本儲存庫（除非另行取得書面許可）。
- **禁止事項**：未經事前書面同意，嚴禁任何商業利用、散布修改後之原始碼或二進位檔，以及於商業硬體／裝置預載或捆綁散布。
- **開源轉換承諾**：若本專案在無接任維護者的情況下永久停止積極開發，著作權人承諾將整份程式碼庫轉換為完整寬鬆的 OSI 核准開源授權（如 MIT 或 Apache 2.0）並開放完整再散布權利。

完整條款與細則請參閱儲存庫根目錄的 [LICENSE](LICENSE)、內附開源字型與函式庫聲明 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，以及提交貢獻前必讀的 [CONTRIBUTING.md](CONTRIBUTING.md)。
