<p align="center">
  <img src="docs/assets/showcase.png" alt="Better Dual Screen Assistant Showcase" />
</p>

# Better Dual Screen Assistant

[English](README.md) | [繁體中文 (台灣)](README.zh-TW.md)

**Better Dual Screen Assistant**（`com.stormpanda.betterdualscreenassistant`）是一款可直接取代並大幅強化雙螢幕掌機內建系統 `DualScreenAssistant`（`com.odin.dualscreen.assistant` / `com.retroidpocket.dualscreen.assistant`）的使用者可安裝強化版助理，支援 **AYN Thor**（`kalama` / Snapdragon 8 Gen 2，Android 13）與 **Retroid Pocket Duo**（`sun` / `CQ7790S`，Android 16）。

它在完整保留原廠 1:1 視覺與功能體驗的同時，進一步加入可自由切換的 **AYN Smooth** 與 **Retroid Pixel** 雙風格介面、以手把操作優先的**上螢幕專屬設定 App**、**24 個可自訂與排序的快捷開關方塊**、**硬體加速雙螢幕與遊戲內錄音錄影**、**精準單一遊戲 FPS 計數器**、**上下螢幕任務互換**、**搖桿 RGB LED 亮度控制**、**Megingiard 主題色票同步**、**Android 13–16 Monet 系統主題注入**、**App 內更新檢查與 Obtainium 整合**，以及支援 Direct Boot、常駐守護與自動卸載復原的**微秒級 `UID 0` Binder 輔助背景程式**。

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

- **跨裝置雙介面風格**：兩種裝置在所有配色主題下皆可自由切換 **AYN Smooth** 與 **Retroid Pixel**（內含 50+ 像素向量圖示、斜角像素幾何、內建像素字型，以及可選的「提升 Retroid 易讀性」字級放大）。
- **硬體自動適配**：`DeviceProfile` 會自動偵測顯示 ID、SurfaceFlinger 實體埠、核心 `bl_power`／OLED 熄屏機制、`IOverviewProxy`／`ILauncherProxy` 下螢幕最近任務、各廠牌按鍵映射 IPC 與裝置專屬功能（如 AYN Thor 的搖桿 RGB 燈光與首頁鎖定）。

---

## 完整文件索引

完整功能與技術規格請見 [`docs/`](docs/) 目錄：

| 文件 | 說明範圍 |
| :--- | :--- |
| **[Security & Privacy Overview](docs/SECURITY.md)** | 安全性與隱私比較摘要、`PServerBinder` 與 `PrivilegedHelperMain` 權限說明及卸載自動復原保證 |
| **[Functional Specification](docs/FUNCTIONAL_SPECIFICATION.md)** | 實體助理鍵狀態機、下螢幕浮動頁籤、24 個快捷方塊與上螢幕設定 App 完整功能指南 |
| **[Technical Architecture](docs/TECHNICAL_ARCHITECTURE.md)** | 3 層特權執行模型、原廠 `DualScreenAssistant` 暫時靜默與多顯示視窗架構深入解析 |
| **[System Integration & Hardware Reference](docs/SYSTEM_INTEGRATION_REFERENCE.md)** | `Settings` 鍵值、系統屬性、廠商 Binder 服務、`sysfs` 感測路徑與 Monet 鍵值完整對照表 |
| **[AYN Thor Hardware Reference](docs/devices/AYN_THOR.md)** | AYN Thor 硬體、AMOLED 雙螢幕、DDIC TE 時脈比、散熱／風扇／RGB `sysfs` 規格 |
| **[Retroid Pocket Duo Hardware Reference](docs/devices/RETROID_POCKET_DUO.md)** | Retroid Pocket Duo 硬體、Android 16、4:3 副螢幕與 `bl_power` 背光控制規格 |
| **[Device Hardware Profile Template](docs/devices/DEVICE_PROFILE_TEMPLATE.md)** | 未來擴充新雙螢幕掌機的 10 段標準化硬體文件範本 |
| **[UI Architecture, Custom Widgets & Theming](docs/UI_AND_THEMING.md)** | 720dp 版面、自訂繪圖元件、12 種主題色票與 Megingiard 設計系統規格 |
| **[Build, Release & Developer Guide](docs/BUILD_AND_RELEASE.md)** | Keystore 簽署、Debug/Release 編譯腳本與 ADB 檢查指令 |
| **[Contributing Guidelines](CONTRIBUTING.md)** | 架構規範、程式碼慣例與授權合規說明 |
| **[Agent Guidelines](AGENTS.md)** | AI 開發代理協作必讀上下文與硬體注意事項 |

---

## 核心功能亮點

### 1. 下螢幕智慧助理浮動面板（AYN Thor `displayId = 4` • Retroid Pocket Duo `displayId = 2`）
- **模式頁籤（Mode）**：
  - **螢幕模式切換**：切換「雙螢幕顯示」、「僅顯示上螢幕」或「僅顯示下螢幕」（熄屏時完整覆蓋狀態列與手勢列），並提供一鍵**上下螢幕任務互換**。
  - **亮度與音量滑桿**：支援雙螢幕連動、單獨調整上／下螢幕亮度與音量，以及 AYN Thor 搖桿 LED 亮度（`0%–100%`）。
- **設定頁籤（Settings）**：
  - **刷新率與精準遊戲 FPS**：一鍵切換 **`60 HZ` / `120 HZ`**，並即時測量前景遊戲真實幀率。
  - **24 個可自訂快捷開關方塊**（`2 × 4` 分頁網格，支援觸控滑動與 **`L1` / `R1`** 切換）：涵蓋原廠控制項（按鍵焦點鎖定、效能模式、風扇控制、清理記憶體、手把模式、旁路充電、震動、LED 燈光、強制橫屏、主題模式）、Android 系統開關（Wi-Fi、藍牙、勿擾、飛航）與實用工具（防誤觸鎖、單雙螢幕截圖、硬體加速單雙螢幕＋內錄音錄影、扳機模式、80% 充電上限、滑鼠模式、按鍵映射、螢幕常亮、首頁鎖定、清理所有任務）。
  - **即時硬體監控面板**：即時顯示 SoC 溫度（支援 `°C` / `°F` 切換）、風扇轉速百分比，以及 CPU 頻率、GPU 頻率、電池功耗（W）與 RAM 用量 4 組環形儀表。

### 2. 上螢幕專屬設定 App（`MainActivity`）
- 支援手把十字鍵／左搖桿、`L1`/`R1` 切換分類、`L2` 微調數值，並可在下螢幕即時預覽；支援視覺化拖曳／手把抓取調整 24 個快捷方塊順序。
- 支援自訂主題色票、13 種強調色與 HSV 自訂調色盤，以及一鍵生成 221 色 Android 13–16 **Monet 系統動態主題**。
- 支援「晉升為管理者（Better Dual Screen Manager）」改名彩蛋與 24 小時自動 GitHub 更新檢查。

### 3. Direct Boot、無痕靜默原廠助理與自動卸載復原
- 支援開機尚未解鎖即運作（`LOCKED_BOOT_COMPLETED`）。
- 透過 `SIGSTOP` 暫時凍結原廠系統助理而不修改系統磁區；一旦解除安裝、停用或取消取代設定，守護程式會自動點亮雙螢幕、恢復亮度觸控並重啟原廠助理。

---

## 快速編譯與安裝

確認掌機已透過 USB 偵錯連線（`adb devices`）：

```bash
# 一鍵編譯並安裝 Debug APK：
./scripts/debug.sh build-install

# 或編譯並安裝 Release APK：
./scripts/release.sh build-install

# 透過 ADB 立即啟動前景服務：
adb shell am start-foreground-service \
  -n com.stormpanda.betterdualscreenassistant/.service.AssistantForegroundService
```

---

## 授權協議

本專案為專有原始碼公開專案，採用自訂 **Better Dual Screen Assistant Source-Available License (Version 1.0)** 授權：僅限個人非商業用途檢視、編譯與執行；未經書面同意禁止任何商業利用或隨硬體預載散布。完整條款請參閱 [LICENSE](LICENSE) 與 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
