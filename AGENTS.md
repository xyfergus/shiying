# 拾影维护与发布约定

目前只维护 Android。iOS 暂停开发，保留源码和历史版本。除非用户明确要求恢复，日常开发、测试和发布均不涉及 iOS。

使用 `python scripts/release.py --publish` 发布，须通过安卓单元测试、Lint、版本和签名检查。仅上传正式签名 APK 和 SHA-256 校验文件。不得上传签名密钥、密码或用户分享文案。

Release 正文只保留 Android 一行直链下载表。构建过程、测试记录和安装教程不放在 Release 正文。
