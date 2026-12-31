# Bravia Family TV · 客厅影院

[English](README.md) · [简体中文](README.zh-CN.md) · [架构说明](docs/ARCHITECTURE.md) · [预装应用审计](docs/PACKAGE_AUDIT_GUIDE.md)

这是一个适合家人用遥控器操作的 Android TV 中文桌面。主页借鉴 Apple TV 的 Top Shelf 布局，三个大入口上方的海报会随焦点切换。电视直接播放夸克网盘里的自有文件，无需 NAS、Docker 或额外的家庭服务器。

| 遥控器操作 | 功能 |
| --- | --- |
| **看电视** · 红键 | 切到选定的 HDMI 输入。可选择冷启动自动切台，HOME 键返回桌面。 |
| **看潮剧** · 绿键 | 打开大字片单，支持置顶、分集文件夹和「接着上次看」。在专区再按一次绿键即可续播。 |
| **夸克追剧** · 黄键 | 浏览电影与分集海报，查看 4K、HDR 标记，使用续播和外挂字幕。 |
| 主页入口向上两次，长按确认键 3 秒 | 进入**设置**，可登录夸克、配对手机、查看诊断、打开索尼原生设置或全部应用。 |

公共推荐海报仅供浏览。实际播放需要自己的片源。彩键可自定义，部分机型会由系统优先处理。

## 兼容性

| 设备或系统 | 验证范围 |
| --- | --- |
| Sony BRAVIA Android TV 12，32 位 `armeabi-v7a` | 真机验证了 HOME、HDMI、彩键、夸克直连、1080p AVC、4K HEVC Main 10、双声道 AAC、SRT 和续播。 |
| Android TV 9–14（API 28–34） | 项目设计支持范围。其他型号和固件需自行验证。部署脚本仅对 Sony 固件和机主用户 0 开放写入。 |

HDR、杜比视界和音频格式取决于片源、屏幕及设备解码器。文件名生成的画质标记不能证明电视已进入对应的显示模式。

## 构建与验证

准备 JDK 17、Android SDK Platform 34、Build Tools 34.0.0 和 platform-tools。配置 `ANDROID_HOME`，或在本地 `local.properties` 设置 `sdk.dir`。脚本还需要 Bash 和 Python 3。

```sh
./gradlew clean testDebugUnitTest assembleRelease lintDebug
for script in scripts/*.sh; do bash -n "$script" || exit 1; done
python3 scripts/test_safety.py
```

Gradle 8.7 包装器会生成经过 R8 优化的 `app/build/outputs/apk/release/app-release.apk`。脚本测试使用模拟 ADB，在本机离线运行。样片测试接口仅存在于调试包。

个人版 Release 默认沿用本机调试证书，请保管好原密钥以便覆盖升级。如需独立发行，请在**首次安装前**选定自己的签名，构建时加 `-PcustomSigning=true`，在本机 `signing.properties` 填写 `storeFile`、`storePassword`、`keyAlias` 和 `keyPassword`。签名配置和密钥均须保密。证书不一致的安装包无法直接覆盖升级。

## 安全部署和备份

只在可信网络上操作自己的电视。在电视上授权电脑并保持原桌面启用。请将下方文档示例地址换成电视的真实 IPv4 地址。可选变量 `SONY_TV_PORT` 默认为 5555。

```sh
export SONY_TV_IP=192.0.2.10
snapshot=$(scripts/01_inspect_and_backup.sh)
printf '%s\n' "$snapshot"
```

检查快照中的型号、固件、原 HOME、机主用户、启用的应用、HDMI 输入和辅助服务。确认无误后，在本机登记这份基线并预览安装计划。

```sh
scripts/01_inspect_and_backup.sh --approve "$snapshot"
scripts/02_install_and_setup.sh
```

**首次安装**时，确认计划后执行 `scripts/02_install_and_setup.sh --apply`。脚本会重新备份，安装 Release，保留已有辅助服务并追加彩键服务，再申请默认 HOME。检测到已有安装时会停止。测试 HOME 和返回键，再测试手动切台。自动识别不明确时，在手机管理台手动指定输入及物理端口。确认正常后再开启开机自动切台。请在私密位置另存完整的 `backups/` 目录，完成后关闭网络调试。

### 一条命令回滚

重新连接同一台电视，授权 ADB 并设置相同的目标环境变量，在项目根目录运行以下命令。

```sh
scripts/04_rollback_all.sh --apply
```

脚本恢复已记录的 HOME、辅助服务原值和由脚本修改过的软件包状态，保留应用、登录与观看历史。停用此桌面前，请先在设置中关闭开机自动切台。若电视身份、固件或系统设置与记录冲突，脚本会停止，请保留原始记录核对。回滚仅覆盖已记录的改动，预装应用脚本的冻结清单默认为空。

## 登录夸克和绑定目录

1. 在**设置**中选择**扫码登录夸克**，用手机夸克 App 扫电视上的登录码并确认。电视会自行完成登录，手机浏览器切到后台也不影响。
2. 用手机相机扫描另一张**手机管理台**二维码。仅在电视设置页可见期间，手机可以通过 `http://<tv-ip>:8765` 访问管理台。每次打开设置都会生成新的配对码。
3. 在**目录**中选择或新建专用影音文件夹，分别绑定潮剧、追剧目录并同步。同步会扫描子目录，避免绑定含个人文件的目录。之后可在电视专区刷新。

## 隐私及社区声明

管理台通过局域网 HTTP 明文通信。能看到配对码的人在本次会话期间均可使用，退出设置后配对码失效。切勿将 ADB 或管理端口开放到公网。优先使用扫码登录，避免经 HTTP 粘贴 Cookie。Android Keystore 保护本地凭据的加密密钥。片单、观看历史、设备快照及导出的设置仍可能涉及个人隐私。

主页会请求豆瓣公共推荐，配置 TMDB 后可获取影片资料。海报使用独立客户端。反馈问题请使用虚构样例，移除网络地址、二维码、标识符、账户信息、文件名、日志和签名链接。

本项目由社区独立开发，与 Sony、Apple、夸克、豆瓣及 TMDB 无隶属关系。仅使用合法授权的账号与自有或获准播放的内容。社区使用的网页接口可能变更或失效，会员权限和服务条款以各平台为准。项目不提供片源、会员权益或登录凭据。

[MIT 许可证](LICENSE) · [第三方声明](THIRD_PARTY_NOTICES.md)
