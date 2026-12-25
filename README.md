# BooksOpdsApp

BooksOpdsApp 是 Android OPDS 閱讀器，可瀏覽書庫、搜尋書籍、查看書籍資訊，並在背景下載書籍到你選擇的資料夾。

## 目前版本

- Version Name: `1.1.6`
- Version Code: `11`
- Application ID: `tw.idv.samliao.opds`
- Min SDK: `24`
- Target SDK: `34`
- Compile SDK: `34`

## 功能

- 讀取 OPDS Feed，支援 HTTP Basic 驗證。只有與書庫網址使用相同通訊協定、主機及連接埠的請求才會帶入書庫帳密。
- 瀏覽 OPDS 子分類，並保留返回上一層的導覽狀態。
- 支援 OPDS `next` / `previous` / `prev` 分頁導覽。
- 支援 OPDS 搜尋連結。
- 在書目列表與書籍詳情顯示封面、書名、作者、簡介與可下載格式。
- 支援 SVG 格式的分類圖示與封面。
- 相容 calibre-web OPDS 的多位作者、HTML／XHTML 簡介與 OpenSearch Atom 搜尋模板。
- 封面可使用與書庫同來源的 HTTP Basic 驗證；驗證圖片不寫入圖片快取。
- 可從書籍詳情選擇任一可用格式下載。同名檔案會另存，下載期間可從通知取消目前的下載。
- 依 URL、MIME type 與 OPDS link 推測下載副檔名。
- 盡量使用伺服器回傳的 `Content-Disposition` 檔名。
- 避免重複加入相同下載任務。
- 支援 OPDS 記憶清單，並加密保存密碼。
- 支援 OPDS 設定檔匯入與匯出。匯出的 JSON 保留明文密碼，方便手動編輯。請妥善保管檔案。
- 支援日夜模式切換並記憶偏好。
- Debug URL 彈窗預設關閉。

## 使用方式

1. 開啟 App。
2. 輸入 OPDS Feed URL。
3. 如 OPDS 需要驗證，輸入帳號與密碼。
4. 點選讀取按鈕載入書庫。
5. 點選分類可進入子分類；點選書籍可查看詳情與下載格式。
6. 可勾選「記憶」保存 OPDS 設定，之後從記憶清單快速載入。

calibre-web 請使用 `https://你的主機/opds`，若部署在子路徑下也需包含該路徑。需要登入時，填入 calibre-web 帳號與密碼；帳號需有下載權限才能下載書籍。

## 選擇下載位置

預設儲存到系統 Downloads。在書庫畫面可先點右上方的展開按鈕，回到連線設定。

1. 點「下載位置」，在 Android 的檔案選擇器中選取或建立資料夾，例如內部儲存空間的 `Books`。
2. 依系統提示授權。App 會記住這個位置，取消選擇則沿用原設定。
3. 要更換資料夾，待下載完成後再點「下載位置」。點「恢復預設」可切回 Downloads。

若資料夾已移除或授權失效，請重新選擇。Android 7 至 9 寫入公用 Downloads 時，系統會要求儲存空間權限。Android 13 以上可自行決定是否允許下載通知。

## 開發環境

- Android Studio
- JDK 17 或 Android Studio 內建 JBR
- Android Gradle Plugin `8.5.2`
- Kotlin `1.9.24`
- Gradle Wrapper `8.7`

## 專案結構

- `app/src/main/java/tw/idv/samliao/opds/MainActivity.kt`: Compose 主畫面與操作流程。
- `app/src/main/java/tw/idv/samliao/opds/OpdsViewModel.kt`: 畫面狀態、導覽、搜尋與下載連結解析。
- `app/src/main/java/tw/idv/samliao/opds/OpdsNavigator.kt`: OPDS link 與 URL 解析。
- `app/src/main/java/tw/idv/samliao/opds/OpdsRepository.kt`: 網路讀取。
- `app/src/main/java/tw/idv/samliao/opds/OpdsParser.kt`: OPDS XML 解析。
- `app/src/main/java/tw/idv/samliao/opds/OpdsDialogs.kt`: 搜尋、錯誤、記憶清單、書籍詳情等對話框。
- `app/src/main/java/tw/idv/samliao/opds/OpdsComponents.kt`: 書籍卡片與可重用 UI 元件。
- `app/src/main/java/tw/idv/samliao/opds/ProfileStorage.kt`: OPDS 設定檔儲存、匯入、匯出與密碼加密。
- `app/src/main/java/tw/idv/samliao/opds/DownloadUtils.kt`: 書籍下載、檔名解析、MIME type 與重複下載處理。

## Debug 建置

```powershell
.\gradlew.bat assembleDebug
```

輸出位置：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Release 建置

```powershell
.\gradlew.bat assembleRelease
```

簽章 APK 會複製到固定輸出位置：

```text
release/[Version Name]/release.apk
```

也可使用 Android Studio 的 `Build > Generate Signed Bundle / APK...` 產生簽章版本。

## 注意事項

- App 目前允許 HTTP 明文流量，以支援區網 OPDS 伺服器。
- 若要公開發佈，建議使用 HTTPS 並收斂 network security 設定。
- 版本更新時，`versionName` 增加後，`versionCode` 也應同步加 1。
- Release 簽章設定放在未納入版本控制的 `keystore.properties`。
