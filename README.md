# 拾影

[下载最新版 APK 和 IPA](https://github.com/xyfergus/shiying/releases/latest) · [iPhone 安装说明](ios/README.md)

复制 X、抖音或 B 站的视频链接或分享文案，打开拾影，点击 **下载复制链接的视频**。保存成功时会短暂弹出提示。

- Android 10 及以上支持直接安装 APK。
- iOS 16 及以上请看 [iOS 工程和安装说明](ios/README.md)。未签名的真机构建需要通过 Xcode 签名，模拟器包仅用于 Mac 上的 iOS 模拟器。

## 安卓使用

1. 将发布页的 APK 文件 传到手机，点开安装。使用原签名旧版本的用户可以直接覆盖升级，保留原有视频和记录。
2. 在 X、抖音或 B 站中打开公开作品，点分享，复制链接。包含链接的整段分享文案可以直接使用。
3. 打开拾影，点击 **下载复制链接的视频**。下载完成后会短暂显示气泡提示。
4. 保存完成后，在系统相册中打开 **拾影** 相册，或用文件管理器进入 **内部存储 / Movies / 拾影**。

也可以从安卓系统分享菜单选择拾影，核对链接后点 **下载**。首页上半部分固定，向上滑动下方列表可浏览最近保存的视频。

## 安卓保存规则

- 每次处理文本中第一条能识别的作品链接。如果没有找到链接，会提示重新复制。
- **B 站** 支持 `b23.tv` 短链接和 `bilibili.com/video/` 下的 BV、av 视频链接。多分 P 视频一次保存一 P，链接带 `?p=2` 时保存第 2 P，未指定时保存第 1 P。短链接失效时可以重新分享或复制视频长链接。
- **抖音** 支持 `v.douyin.com` 分享短链接、`www.douyin.com/video/作品编号`、`www.iesdouyin.com/share/video/作品编号/` 和常见的 `modal_id` 作品链接。短链接会先解析为作品编号。按分享页提供的地址保存 MP4，保留原文件的水印和片尾。短链接失效时可以重新分享或使用作品长链接。
- **X** 支持 `x.com`、`twitter.com` 和常见的手机分享链接，可带查询参数或 `/video/1` 等后缀。只处理当前帖子直接附带的视频。同一帖子有多个视频时逐个保存，每个优先下载高码率 MP4。即使链接带视频序号，也按整条帖子处理。`t.co` 短网址需要先在浏览器中展开。
- 文件按 `Bilibili_BV号_P分P号_1.mp4`、`Douyin_作品编号_1.mp4` 或 `X_帖子编号_视频序号.mp4` 命名。B 站同一分 P 的长短链接和 av 链接共用一份文件，抖音同一作品的短链接和长链接也共用一份文件。在当前应用的保存目录内检测到同名成品时跳过，重试可以补齐没成功的部分。移动、改名或卸载重装后可能无法识别原文件。
- 首页显示本次安装所保存的最近 6 个可用视频。点视频可交给系统播放器打开，点右侧分享图标可选择其他应用。卸载拾影不会清除已经保存到相册的视频。
- 下载期间可以切换应用，也可以在拾影里取消。取消时保留已完成的视频。应用被系统强制关闭后，请重新粘贴链接。

## 使用限制与隐私

- 仅支持无需登录即可访问且能取得 MP4 地址的公开作品。纯文字、图文、动图、引用帖中的视频和回复中的视频不会被下载。暂不支持私密作品、受限内容、外部播放器、直播和只有 HLS 播放列表的视频。抖音分享页明确标为禁止下载或不可播放的作品会被跳过。
- 应用只在用户点击下载按钮时主动读取剪贴板。联网前在本机提取短码、作品编号或分 P 序号，不上传文案中的其他内容。请求使用 HTTPS，网络服务会收到正常请求所包含的 IP 等信息。
- B 站短码由 `b23.tv` 展开，作品和播放信息由 `api.bilibili.com` 提供，视频从 B 站视频服务器下载。仅保存允许下载并提供完整单文件 MP4 的公开投稿，画质由平台提供。付费、试看、互动、分段或仅提供音画分离的内容暂不支持。
- 抖音短码由 `v.douyin.com` 解析，应用使用作品编号读取 `www.iesdouyin.com` 的公开分享页。视频由抖音播放服务和视频服务器提供。此流程不经过 X 的解析服务。分享页结构或服务器域名发生变化时，可能需要更新应用。
- X 帖子数字编号交给第三方 [FxEmbed](https://github.com/FxEmbed/FxEmbed/blob/main/docs/specs/fxtwitter-openapi.json) 查询。请确保手机网络能访问 `api.fxtwitter.com` 和 `video.twimg.com`。
- 如果检测失败，请检查作品是否仍然公开、网络是否可用。下载失败时请检查手机剩余空间，再次点击下载按钮。连接初期如遇短暂中断，应用会自动重试一次。
- 只使用联网和数据同步前台服务所需的权限。无需授予整个相册的读取权限。下载进度可直接在应用内查看。
- 请只保存你有权下载的视频。

## 安卓源码与构建

使用原生 Java 和 Android 标准库。目标 API 36，最低 API 29。使用 JDK 17 或 21、Android SDK Platform 36 和 Build Tools 35.0.0，配置好 `ANDROID_HOME` 后在项目根目录执行以下命令。

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

可直接安装的调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。调试包具有独立的应用 ID，可与正式包并存。

正式构建运行 `.\gradlew.bat assembleRelease`。项目根目录下的 `.signing/shiying.p12` 与 `.signing/password.txt` 用于本地正式签名，密钥别名为 `shiying`。缺少这两个文件时生成未签名的正式包。源码压缩包不含签名材料。需要覆盖更新已安装正式版时，务必保留原签名材料，并将其与源码分开妥善备份。

| 文件 | 用途 |
| --- | --- |
| `MainActivity.java` | 粘贴与分享、显示进度、播放和分享本机视频 |
| `PostLink.java` | 识别平台、提取编号或短码、生成文件名 |
| `VideoPost.java` | 分析 X 帖子媒体、筛选 MP4、按码率排序 |
| `DouyinPost.java` | 读取抖音分享页中的作品数据、检查作品编号和视频地址 |
| `BilibiliPost.java` | 核对 B 站视频编号和下载权限、选择分 P、检查 MP4 主备地址 |
| `DownloadClient.java` | 展开短链接、请求作品信息、检查跳转地址、流式下载和文件头检查 |
| `SaveService.java` | 前台下载、进度和取消 |
| `VideoLibrary.java` | 使用 [MediaStore](https://developer.android.com/training/data-storage/shared/media) 写入相册、核对视频轨和时长、跳过重复项 |
| `app/src/test` | 无需联网的解析和下载单元测试 |

## 发布新版本

同步更新安卓和 iOS 的版本号，递增构建号，提交并推送到 main。发布机需要已登录的 GitHub CLI、Python 3、JDK、Android SDK Build Tools 36.0.0 和原安卓签名文件。

- 运行 `python scripts/release.py` 构建并预览，结果在 `dist/v版本号/`。
- 运行 `python scripts/release.py --publish` 构建并发布。安卓用本机密钥签名，iOS 由 GitHub Actions 构建。脚本将真机版打成未签名 IPA，和 APK、校验文件一起上传，核验后公开发布。

若上传校验失败，请检查 GitHub 草稿，避免重复创建同名版本。
