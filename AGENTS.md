# 拾影发布约定

每次发布新版本都要同时提供正式签名 APK 和未签名真机 IPA。使用 `python scripts/release.py --publish`，发布前确认两端测试通过。不得上传签名密钥、密码或用户分享文案。

Release 正文只保留 Android 和 iOS 两行直链下载表，IPA 标明需自行签名。构建过程、测试记录和安装教程不放在 Release 正文。
