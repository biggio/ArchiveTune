# ArchiveTune (Personal Fork) - Antigravity 開發與移植指引手冊 (gemini.md)

本文件專為 **Antigravity AI 助理** 與開發者設計，記錄此專案的環境需求、分支架構、客製化功能實作細節、編譯與發布流程，以利在不同 Antigravity 環境或新機器上快速重建與接手維護。

---

## 1. 專案背景與倉庫架構

- **專案簡介**：ArchiveTune 是一款開源的 Android 音樂串流播放器（基於 ViMusic / InnerTune 架構優化）。
- **個人倉庫 (origin)**：`git@github.com:biggio/ArchiveTune.git`（主分支：`main`）
- **官方上游 (upstream)**：`https://github.com/rukamori/ArchiveTune.git`
- **版本規範**：
  - 採用 **`<upstream-version>-r<N>`** 獨立修訂版號架構（當前版本：`16.1.0-r3`，對應上游 `16.1.0`）。
  - **核心精神**：保留 upstream 主版本號（如 `16.1.0`），後綴個人修訂號（`-r1`, `-r2`, `-r3`），避免上游更新時產生版本合併衝突。
  - `versionCode` 採用 `(upstream_versionCode * 100) + revision`（例如上游 144 -> 本專案 `14403`），確保 Android 系統安裝升級時 versionCode 永遠單調遞增（14403 > 14402 > 14401 > 14302）。
  - **自動推送版本 Tag 規範**：**只要 upstream 有新版更新，完成同步與驗證後，必須一併建立並推送版本 Tag（例如 `v16.1.0-r3`）至 GitHub**。此操作會自動觸發 GitHub Actions 的 `ota-release.yml` 工作流進行編譯並建立 GitHub Release，確保 OTA 更新通道第一時間向使用者推送最新版本。

---

## 2. 環境與相依依賴 (Environment Setup)

在全新環境或新主機上建立此專案，需滿足以下條件：

### A. 必要路徑與環境變數 (macOS 範例)
```bash
# 1. 指定 JDK 21 (推薦直接使用 Android Studio 內建的 JBR)
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"

# 2. 指定 Android SDK 路徑
export ANDROID_HOME="$HOME/Library/Android/sdk"

# 3. 確保 local.properties 包含 SDK 路徑
echo "sdk.dir=$ANDROID_HOME" > local.properties
```

### B. Git 倉庫與子模組初始化 (Submodules)
本專案高度依賴 Git 子模組（`core`, `lyrics`, `IconPack`, `morideobfuscator`），**Clone 專案後必須完整初始化子模組**：
```bash
git clone git@github.com:biggio/ArchiveTune.git
cd ArchiveTune
git submodule update --init --recursive

# 設定 upstream 遠端以利未來同步上游更動
git remote add upstream https://github.com/rukamori/ArchiveTune.git
```

---

## 3. 本專案核心客製化功能實作總覽

接手此專案時，需注意以下已實作的自訂功能，切勿在重構或同步上游時被意外覆蓋：

### ① 啟動時自動播放 (Auto-Play On Start)
- **功能描述**：冷啟動 App 後自動開始播放音樂。
- **播放選曲邏輯（`MusicService.ensureAutoPlayOnStart`）**：
  - 啟動後最多等待 **5 秒網路寬限期**（`waitForNetworkForAutoPlay(5_000L)`）供車機 4G / 熱點連線就緒。
  1. **有網路時**：
     - 優先恢復關閉 App 前最後停留在待播清單（Queue）中的歌曲與進度；**但若上次佇列本身是 Liked Songs（標題、playlistId 為 `LM`/`LP_LIKED`，或無標題/Quick Picks 且全曲皆為按讚歌曲），則跳過不播**，改建立新的線上推薦清單。
     - 無可用上次佇列時，從 YouTube 首頁（`YouTube.home()`）抓取多首推薦歌曲建立靜態 `ListQueue`（**過濾掉 Liked Songs 與時長 ≥ 30 分鐘的歌曲**）；若失敗或為空，才退回本地非按讚候選（Quick Picks → Recent → All Songs，同樣套用 `filterMaxDuration()`）。有網路時絕不退回 Liked Songs。
  2. **無網路時**（5 秒寬限期後仍離線）：
     - 優先恢復上次佇列；若無上次佇列，依序挑選：**已下載／快取／本地非按讚歌曲**（播放時間降冪）→ **已下載／快取／本地按讚歌曲** → **Liked Songs**（最終備援）。
     - 若離線起播後才恢復網路，不中斷當前歌曲，僅在接近佇列尾端或播完時由 Continue Playing 銜接線上相似歌曲。
- **核心代碼檔案**：
  - `app/src/main/kotlin/moe/rukamori/archivetune/constants/PreferenceKeys.kt`：`AutoPlayOnStartKey`
  - `app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/settings/PlayerSettings.kt`：設定介面「啟動時自動播放」開關（預設開啟）。
  - `app/src/main/kotlin/moe/rukamori/archivetune/MainActivity.kt`：冷啟動監聽器 `LaunchedEffect(playerConnection, autoPlayOnStart)`，委派呼叫 `connection.ensureAutoPlayOnStart(fadeIn = true)`。
  - `app/src/main/kotlin/moe/rukamori/archivetune/playback/MusicService.kt`：統一負責網路等待、Liked Songs 跳過判定、線上／離線冷啟動選曲與隊列狀態恢復。
  - `app/src/main/kotlin/moe/rukamori/archivetune/playback/PlayerConnection.kt`：暴露 `ensureAutoPlayOnStart(fadeIn = true)`。

### ①-b 相似歌曲自動續播 (Continue Playing / AutoLoadMore) 修復
- **問題背景**：原版 `YouTubeQueue` 在 `playlistPanelRenderer` 非空但缺少 `automixPreviewVideoRenderer` 時不會退回 `RDAMVM` 電台；`MusicService` 以 `player.mediaItemCount - player.currentMediaItemIndex <= 3` 判斷剩餘曲數（Shuffle 下不準確），且在 `recommendationQueue` 耗盡或結果皆重複時會永久卡死；`STATE_ENDED` 時若 `currentQueue.hasNextPage()` 也未呼叫 `extendExplicitQueue()`。
- **修復細節**：
  - `app/src/main/kotlin/moe/rukamori/archivetune/playback/queues/YouTubeQueue.kt`：`getInitialStatus()` 在僅有種子歌曲且無 continuation 時退回 `RDAMVM<videoId>` 電台，再無結果則退回 `YouTube.related(relatedEndpoint)`，並保存 `lastRelatedEndpoint`。
  - `app/src/main/kotlin/moe/rukamori/archivetune/playback/MusicService.kt`：新增 shuffle-aware `remainingQueueItemsFromCurrent()`；`onInfiniteQueueEnabled()` 在既有推薦耗盡或全為重複歌曲時以尾端歌曲重新 seeding（`RDAMVM` + `YouTube.related` 備援）並以 15 秒冷卻防迴圈；強化 `STATE_ENDED` 後的 `seekTo`/`prepare`/`play` 續播；網路恢復且接近尾端時自動觸發續播（保留 Repeat All 循環佇列、僅在 Repeat Off 下無限續播）。
  - **排除時長 ≥ 30 分鐘歌曲規則**：於 `app/src/main/kotlin/moe/rukamori/archivetune/playback/queues/Queue.kt` 定義 `MAX_CONTINUE_PLAYING_DURATION_SECONDS = 1800`（30 分鐘）與 `filterMaxDuration()`（未知時長 `<= 0` 或 `null` 保留，不誤殺）；於 `MusicService.kt` 的 `onInfiniteQueueEnabled()`、`requestRecommendations()`、`extendExplicitQueue()`（僅限 `recommendationOnlyContinuation` 或 `isRadio`）、`startRadioSeamlessly()`、`playQueue()`（僅限 `queue.isRadio`，保留手動選中的種子曲）、以及 `buildOnlineColdStartItems()` 全面套用。使用者手動播放的單曲、專輯與自訂歌單不受影響。

### ② 啟動播放第一首 3 秒平滑音量淡入 (Audio Fade-In)
- **功能描述**：App 自動啟動播放時，第一首歌曲強制進行 3 秒由 0% 平滑漸升至目標音量的淡入，避免突然的大音量嚇到使用者。
- **核心代碼檔案**：
  - `app/src/main/kotlin/moe/rukamori/archivetune/playback/MusicService.kt`：
    - `startFadeIn(durationMs = 3,000L)`：透過三次平滑曲線（smoothstep）控制 ExoPlayer 音量。
    - 加入 `isFadingIn` 保護旗標，防止 2,000ms 音量看門狗（Volume Watchdog）將正在淡入的音量強行重置為 100%。
  - `app/src/main/kotlin/moe/rukamori/archivetune/playback/PlayerConnection.kt`：擴充 `startPlaybackExplicitly(fadeIn = true)` 與 `playQueue(..., fadeIn = true)`。

### ③ GitHub Releases OTA 線上自動更新系統
- **功能描述**：App 內建檢查更新機制直接讀取 GitHub Releases，下載 APK 並呼叫原生安裝器。
- **客製化亮點**：
  1. **預設倉庫指向個人 Fork**：`app/build.gradle.kts` 中將 `githubOwner` 改為 `"biggio"`。
  2. **UI 自由切換更新來源**：在「設定 > 檢查更新」中新增來源切換卡片：
     - 個人分支（Fork - `biggio/ArchiveTune`）
     - 原作者官方（Official - `rukamori/ArchiveTune`）
     - 自訂倉庫（Custom - 任意 `owner/repo`）
  3. **智慧 APK 資產匹配 (Smart Asset Matching)**：`app/src/main/kotlin/moe/rukamori/archivetune/utils/Updater.kt` 支援相容 Debug / Release、Universal / ARM64 APK 匹配，避免原版固定檔名報 404 的問題。
  4. **未知來源安裝權限引導**：`app/src/main/kotlin/moe/rukamori/archivetune/utils/AppUpdateInstaller.kt` 在 Android 8.0+ 自動引導開啟 `ACTION_MANAGE_UNKNOWN_APP_SOURCES` 權限。
  5. **專屬發布工作流**：`.github/workflows/ota-release.yml` 支援推送標籤 `v*` 自動打包發布 **Release Universal APK**（僅產出 `app-gms-mobile-universal-release.apk`，不再建置或上傳 `.debug` APK）。

### ④ 獨立修訂版號比較器 (`<upstream-version>-r<N>`)
- **功能描述**：官方原版 SemVer 僅比對 3 段式 `X.Y.Z`，若使用 `-r1` 會被誤判為 Pre-release 而無法從上游官方版本順利升級。
- **核心代碼檔案**：
  - `app/src/main/kotlin/moe/rukamori/archivetune/utils/Updater.kt`：
    - 正則式升級：`Regex("""(?i)\bv?(\d+)\.(\d+)\.(\d+)(?:(?:\.|\-r)(\d+))?(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?\b""")`
    - `SemVer` 結構新增 `revision: Int = 0`，支援精確判定 `16.1.0-r1 > 16.1.0` 與 `16.1.0-r2 > 16.1.0-r1`，並完全相容未來的上游更新（`16.1.1 > 16.1.0-r<N>`）。

### ⑤ libquickjs.so 閃退熱修復 (Hotfix: YouTube Player Script Crash) [已隨上游修復解除]
- **問題背景**：YouTube 於 2026 年 9 月更換播放器 `base.js`，引入深層遞迴陣列轉換，導致內嵌的 QuickJS 引擎原生執行緒 Stack 耗盡爆掉（`libquickjs.so` SIGSEGV 閃退）。
- **處理現況**：
  - **上游官方已正式修復**：ArchiveTune upstream 官方已發布新版（v15.1.0 及更新 commit），在官方的 `morideobfuscator` 中已整合 `WORKER_STACK_SIZE_BYTES` 擴展與防禦遞迴陣列轉換溢出機制（參見 upstream commit `f332845` 與 `51816ad`）。
  - **本版本解除熱修復**：我們不再需要手動鎖定 commit 或自行維護該熱修復，直接對齊並同步 upstream 最新版本子模組。

### ⑥ CI / GitHub Actions 簽署備援修復
- **問題背景**：原版 `.github/workflows/build.yml` 和 `release.yml` 依賴第三方 Action 並強制要求 `secrets.KEYSTORE`，在個人 Fork 執行時必會報錯 `Cannot find signingKey/ANDROID_SIGNING_KEY`。
- **修復方案**：
  - 改用 Android SDK 原生 `apksigner`。
  - 當偵測不到 `secrets.KEYSTORE` 時，自動在 runner 生成 `debug.keystore` 進行有效簽署，確保 CI 建置 100% 成功。
- **節省 Actions 額度規範**：
  - 為避免推送 `main` 時自動觸發 8 個平行編譯 jobs 耗盡 GitHub Actions 額度，以下上游工作流已全部改為 **僅手動觸發 (`workflow_dispatch`)**：`build.yml`、`release.yml`、`notify_user.yml`、`build_pull_request.yml`、`duplicate-check.yml`（`cleanup.yml`、`header.yml` 原即手動）。
  - 本倉庫**唯一自動觸發**的工作流為 `.github/workflows/ota-release.yml`（僅在推送 `v*` Tag 時建置單一 `app-gms-mobile-universal-release.apk`）。
  - 日後執行 `git merge upstream/main` 時，若上述工作流有衝突，請務必保留 `workflow_dispatch`-only 設定。

---

## 4. 常見操作指令 (Commands Cheat Sheet)

### 本地編譯除錯版本 (Debug APK)
```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$JAVA_HOME/bin:$PATH"

./gradlew assembleGmsMobileUniversalDebug -x lint
# 產出路徑：app/build/outputs/apk/gmsMobileUniversal/debug/app-gms-mobile-universal-debug.apk
```

### 本地編譯發布版本 (Release APK)
```bash
./gradlew assembleGmsMobileUniversalRelease -x lint
# 產出路徑：app/build/outputs/apk/gmsMobileUniversal/release/app-gms-mobile-universal-release-unsigned.apk
```

### 代碼格式化 (Spotless)
若編譯時遇到 Spotless / KtLint 格式報錯：
```bash
./gradlew spotlessApply
```

### 同步上游更新與發布標準流程 (Upstream Sync & Release SOP)
每當官方 upstream 發布新版本時，請依照下列標準 SOP 執行：
1. **抓取上游更新並合併**：
   ```bash
   git fetch upstream
   git merge upstream/main
   git submodule update --init --recursive
   ```
2. **依規範調整版本號 (`app/build.gradle.kts`)**：
   - 保留上游版本號作為主版號，後綴 `-r1`，並換算相應的 `versionCode`：
     ```kotlin
     versionCode = 14403 // (upstream_versionCode * 100) + revision
     versionName = "16.1.0-r3"
     ```
3. **解決衝突與編譯驗證**：
   ```bash
   ./gradlew :app:compileGmsMobileUniversalDebugKotlin -x lint
   ```
4. **提交代碼並推送至 `main`**：
   ```bash
   git push origin main
   ```
5. **一併建立並推送版本 Tag 到 GitHub（觸發 OTA 發布）**：
   - **核心規範**：**只要 upstream 有新版更新，完成同步後必須一併建立並推送版本 Tag 至 GitHub**。
     ```bash
     git tag v16.1.0-r3
     git push origin v16.1.0-r3
     ```
   - GitHub Actions 的 `ota-release.yml` 會自動觸發建置流程，編譯 Universal APK 並發布至 GitHub Releases，使用者即可在 App 的「設定 > 檢查更新」立即收到 OTA 更新通知！

---

## 5. 檔案結構速查

- `app/build.gradle.kts`：App 版本代碼、發布者名稱、Flavor 與簽署設定。
- `app/src/main/kotlin/.../playback/MusicService.kt`：播放核心服務、淡入控制、隊列持久化。
- `app/src/main/kotlin/.../playback/PlayerConnection.kt`：UI 與 Service 溝通橋樑。
- `app/src/main/kotlin/.../MainActivity.kt`：冷啟動自動播放判定與隊列恢復。
- `app/src/main/kotlin/.../utils/Updater.kt`：OTA 版本比較、API 請求、快取管理。
- `app/src/main/kotlin/.../utils/AppUpdateInstaller.kt`：APK 下載與系統安裝器呼叫。
- `app/src/main/kotlin/.../ui/screens/settings/UpdateScreen.kt`：更新介面與更新來源切換。
- `morideobfuscator/`：子模組，包含 YouTube 播放器解密與 QuickJS 執行環境。
- `.github/workflows/ota-release.yml`：專屬 OTA 自動化打包發布工作流。
