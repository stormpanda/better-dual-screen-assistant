# Broadcast Intents Reference

Better Dual Screen Assistant (BDSA) provides an **opt-in** set of Android Broadcast Intents so external automation tools — such as **Key Mapper**, **Tasker**, **MacroDroid**, or `adb shell am broadcast` — can bind dual-screen actions to hardware buttons or custom routines without interrupting fullscreen games.

---

## 1. Enabling Broadcast Intents

Broadcast Intents are **disabled by default**.

1. Open **Better Dual Screen Assistant → Broadcast Intents** (at the bottom of the Settings sidebar).
2. Enable **Enable Broadcast Intents**.
3. *(Optional)* Toggle **Show Toast Feedback** (enabled by default) to control confirmation toasts for display and hardware actions.
4. Tap any action card in the reference list to copy its exact action string to the clipboard.
5. *(Optional)* If you prefer to trigger the overlay or bottom-screen blanking exclusively from your own mapped buttons, you can disable the default physical short-press / double-press or long-press gestures in **Settings → General**.

> **Security & Privacy Model**
> - **Zero Surface When Off**: BDSA does not declare a manifest `<receiver>` for these actions. `AssistantForegroundService` registers the receiver dynamically **only** while **Enable Broadcast Intents** is turned on, and unregisters it immediately when turned off.
> - **Awake & Unlocked Gate**: All external broadcast intents are ignored while the device is asleep (`!isInteractive`) or locked (`isKeyguardLocked`).
> - **Mandatory Capture Feedback**: **Screenshot** and **Screen Record** always display an on-screen toast (automatically falling back to the top display if the bottom display is turned off) regardless of the **Show Toast Feedback** toggle, ensuring captures can never happen silently.

---

## 2. Supported Broadcast Actions

All string extras are case-insensitive. Numeric and boolean extras accept both native typed extras (`Int`, `Boolean`) and string-encoded values (e.g., `"75"`, `"+10"`, `"true"`), which makes configuration in Key Mapper forgiving.

### Capture & Recording

| Action | Extras | Defaults & Behavior |
| :--- | :--- | :--- |
| `com.stormpanda.betterdualscreenassistant.action.SCREENSHOT` | `target`: `top` \| `bottom` \| `both`<br>`combine`: `true` \| `false` | Defaults to `target = "both"`. When `combine` is omitted, inherits BDSA's **Combine Top & Bottom** setting. Always shows a confirmation toast. |
| `com.stormpanda.betterdualscreenassistant.action.SCREEN_RECORD` | `action`: `start` \| `stop` \| `toggle`<br>`target`: `top` \| `bottom` \| `both` | Defaults to `action = "toggle"`, `target = "both"`. Always shows start/stop confirmation toasts. |

### Dual-Screen Display & Focus

| Action | Extras | Defaults & Behavior |
| :--- | :--- | :--- |
| `com.stormpanda.betterdualscreenassistant.action.DISPLAY_MODE` | `mode`: `dual` \| `top_only` \| `bottom_only` \| `toggle_top` \| `toggle_bottom` | Required `mode` extra. `toggle_bottom` toggles between `dual` and `top_only`; `toggle_top` toggles between `dual` and `bottom_only`. |
| `com.stormpanda.betterdualscreenassistant.action.SWAP_SCREENS` | *(none)* | Swaps active foreground apps between the top and bottom displays. |
| `com.stormpanda.betterdualscreenassistant.action.OVERLAY` | `action`: `toggle` \| `show` \| `hide`<br>`tab`: `mode` \| `settings` (or `0` \| `1`) | Defaults to `action = "toggle"`. Wakes a blanked bottom screen when showing/toggling. Never shows a toast. |
| `com.stormpanda.betterdualscreenassistant.action.RECENTS` | `display`: `bottom` \| `top` | Defaults to `display = "bottom"`. Toggles Recent Apps on the target display, waking it if blanked and dismissing the assistant overlay if open. Never shows a toast. |
| `com.stormpanda.betterdualscreenassistant.action.BRIGHTNESS` | `display`: `top` \| `bottom` \| `both`<br>`value`: `0–100` **or**<br>`delta`: signed int (e.g. `+10`, `-10`) **or**<br>`direction`: `up` \| `down` with optional `step` (`1–100`) | Defaults to `display = "both"` and `step = 10`. Priority if multiple adjustment extras are present: `value` > `delta` > `direction`. |

### Handheld Hardware & Gaming Controls

| Action | Extras | Defaults & Behavior |
| :--- | :--- | :--- |
| `com.stormpanda.betterdualscreenassistant.action.CONTROLLER_STYLE` | `mode`: `xbox` \| `standard` \| `disabled` \| `cycle` | Defaults to `cycle` (`Xbox` → `Standard` → `Disabled`). `odin` (AYN Thor) and `retro` (Retroid Pocket Duo) are accepted as aliases for `standard`. |
| `com.stormpanda.betterdualscreenassistant.action.TRIGGER_MODE` | `mode`: `analog` \| `digital` \| `both` \| `cycle` | Defaults to `cycle` (`Analog` → `Digital` → `Both`). |
| `com.stormpanda.betterdualscreenassistant.action.MOUSE_MODE` | `mode`: `on` \| `off` \| `toggle` | Defaults to `toggle`. Enables or disables virtual gamepad-to-mouse cursor mode. |
| `com.stormpanda.betterdualscreenassistant.action.MICROPHONE` | `mode`: `on` \| `off` \| `mute` \| `unmute` \| `toggle` | Defaults to `toggle`. Toggles system-wide microphone access via Android Sensor Privacy (synced with Android's native **Mic access** tile). |

---

## 3. Key Mapper Setup Example (Dual-Screen Screenshot)

1. In BDSA, open **Settings → Broadcast Intents**, turn on **Enable Broadcast Intents**, and tap the **Screenshot** card to copy its action string.
2. In **Key Mapper**, create a new key map and record your desired trigger (e.g., long-press **Back**).
3. Add an **Action → Intent**:
   - **Target**: `Broadcast receiver`
   - **Action**: `com.stormpanda.betterdualscreenassistant.action.SCREENSHOT`
   - **Package** *(optional)*: `com.stormpanda.betterdualscreenassistant`
   - **Extras** *(optional)*:
     - String extra `target` = `both` *(default if omitted)*
     - Boolean extra `combine` = `true` *(optional override)*
4. Save the key map. Because broadcasts do not launch an Activity, pressing your mapped key captures both screens cleanly without pausing or unfocusing fullscreen games.

---

## 4. Testing via ADB

```bash
# Capture both screens (using current Combine Both setting)
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.SCREENSHOT --es target both

# Capture both screens stitched into a single image
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.SCREENSHOT --es target both --ez combine true

# Toggle screen recording of both screens
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.SCREEN_RECORD --es action toggle --es target both

# Toggle bottom screen blanking
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.DISPLAY_MODE --es mode toggle_bottom

# Toggle Recent Apps on the bottom screen (default)
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.RECENTS

# Toggle Recent Apps on the top screen
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.RECENTS --es display top

# Increase top screen brightness by 10%
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.BRIGHTNESS --es display top --es direction up

# Cycle controller style (Xbox / Odin or Retro / Disabled)
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.CONTROLLER_STYLE

# Toggle system microphone mute/unmute
adb shell am broadcast -a com.stormpanda.betterdualscreenassistant.action.MICROPHONE --es mode toggle
```

---

## 5. Device Compatibility

All 11 broadcast actions work on both **AYN Thor** (`displayId = 4`, Android 13) and **Retroid Pocket Duo** (`displayId = 2`, Android 16):
- Brightness and display-mode actions automatically resolve the active device's bottom display ID and blanking method (`IDisplayManager` on AYN Thor, `bl_power` sysfs on Retroid Pocket Duo).
- `RECENTS` automatically resolves the active device's bottom display ID (`4` on AYN Thor, `2` on Retroid Pocket Duo) and invokes `OverviewProxyClient` (`IOverviewProxy` on Android 13 / `ILauncherProxy` on Android 16, with `input -d <displayId> keyevent 187` fallback).
- Controller style toasts and Settings hints automatically adapt to the device's standard layout label (**Odin** on AYN Thor, **Retro** on Retroid Pocket Duo).
