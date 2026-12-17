# 智慧校园

玉林职业技术学院智慧校园平台的课表查看与自动签到工具（Android）。

纯 Java 实现，零第三方依赖，APK 约 320 KB。

## 功能

- **课表查看**：周次切换、一周七天横条、当日课程与教室
- **自动签到**：签到窗口开始后 60 秒自动提交，失败重试
- **手动签到**：可签到的课点一下立即签到
- **签到状态**：已签到 / 立即签到 / 未签到 / —
- **课程提醒**：每天 07:30 / 14:10 / 19:00 推送当天课程
- **外观设置**：深浅色、九套配色、卡片浓度
- **学习通**：内嵌课程与作业（网页版）
- **应用内更新**：检查版本、下载、自动安装

## 构建

需要 Android SDK（build-tools 34、platform android-34）、JDK 17：

```bash
./build.sh
```

产出 `ylzy-autosign.apk`。

### 在 ARM 设备上构建

Google 的 `aapt2` / `zipalign` 只有 x86_64 版本，ARM 上要用 qemu 转译：

```bash
apt install qemu-user-static openjdk-17-jdk-headless zip unzip
# 准备 x86_64 glibc sysroot 后
qemu-x86_64-static -L /root/x86root $ANDROID_HOME/build-tools/34.0.0/aapt2 version
```

`build.sh` 里的 `Q="qemu-x86_64-static -L /root/x86root"` 就是对这两个工具的包装。

## 目录

```
src/com/ylzy/autosign/
├── MainActivity.java      界面、课表、外观设置
├── SignService.java       签到守护、通知
├── Api.java               平台接口 + RSA 加密
├── UpdateDialog.java      更新弹窗
├── ApkFileProvider.java   安装包共享
└── BootReceiver.java      开机自启
AndroidManifest.xml
build.sh
res/                       图标、主题
```

## 使用

1. 安装 APK
2. 填学号密码，点「保存并启动守护」
3. 允许通知权限
4. 点「关闭电池优化」，在列表里选不优化

## 许可

**仅限个人学习与日常使用。**

禁止商业用途、禁止转售、出租、收费或以任何形式变相牟利。

违反上述条款者，作者将依法追究法律责任。

原作者：huahuikuxie
联系：huahuikuxie@163.com

详见 [LICENSE](LICENSE)。
