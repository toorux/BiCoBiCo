# 账号与鉴权对照

基线为 BiCoBiCo `kettu/9` 的 `6a40c3ba9b0f5c4c681b2e9e2b7e4ee3c5dcbc52`。对照版本为 [PiliPlus 固定提交](https://github.com/bggRGjQaUbCoE/PiliPlus/tree/c9e6c2f78fb11f5ecad8533881e39d192595a312/lib)。下表中的 Dart 文件均相对此版本的 `lib/`，Kotlin 文件相对本项目主代码目录。只读查阅源码，未执行上游代码。

**默认构建提供 Web 扫码、短信、多账号和匿名用途。** 仓库没有与本应用匹配的移动客户端授权。移动扫码、移动推荐、带用户身份的移动弹幕和移动续期、撤销只在本地合成测试中验证过。没有据此推断日本网络下的弹幕条数或直播首帧有改善。

## 调用链与证据

| PiliPlus 文件与行为 | BiCoBiCo 实际路径 | 差异及依赖 | 本地测试 |
|---|---|---|---|
| `pages/login/view.dart:597–600`、`pages/login/controller.dart:76–109,212–241,469–477,675–692` 区分扫码、短信、密码和 Cookie 登录。扫码成功读取 data 顶层令牌和 cookie_info | `content/AccountPage.kt`、`SmsLogin.kt`、`data/Session.kt` 保留 Web 扫码、短信。双凭据使用单独入口，共用身份验证与写入事务 | 沿用 Web 短信。没有收集密码或导入用户 Cookie。旧 Web 账号不自动升级 | AccountIntegrationTest 的 Web、短信、双凭据、迁移和异常测试 |
| `http/login.dart:34–69`、`http/api.dart:623–628`、`utils/app_sign.dart:7–53` 使用签名的 TV 二维码生成及轮询 | `MobileAuth.kt` 用固定 HTTPS 路由、签名查询、一次性 POST。支持顶层与 token_info，检查有效期、移动 UID、DedeUserID 与 Web nav。扫码绑定原会话和单调时钟，刷新或取消会作废旧票据 | 需本应用可用的签名与 TV 授权。身份一致性依赖可信签发响应及独立 Web 验证，未证明服务端接受移动令牌 | qrThroughNavAndEncryptedRestart、incompleteStaleExpiredOrMismatchedNeverReplacesOwner |
| `utils/accounts/account.dart:49–143,253–297`、`utils/accounts.dart:29–49,73–89` 用 Hive 保存账号和用途。refresh 恢复映射、激活设备 | `Accounts.kt`、`Session.kt` 沿用 noBackupFilesDir、Android Keystore 和 AES-GCM。版本 2 整体加密，AtomicFile 替换，原格式先验证。解密或迁移失败保留原文件，显式清除需要确认 | 恢复映射不续期。JVM 用临时测试密钥和内存盘，Android Keystore、断电恢复需设备验证 | webSmsAndMigrationOnlyPublishAfterSuccessfulWrite、routesPersistAndOneSidedLogoutKeepsOtherUsers |
| `utils/accounts/account_manager/account_mgr.dart:43–100,182–240` 选择账号、区分 Web 和 App、回写 Cookie | `WebRequests.kt`、`Session.kt`、`Accounts.kt` 分账号维护 WBI、用户 Cookie 和 CSRF，按固定域、端口和路径发出。云端轮换会话时重查 UID，旧响应失效 | 仅保存站点根作用域的白名单登录 Cookie。忽略更窄作用域，不扩大到其他主机。客户端上下文独立获取。禁止携带身份跟随重定向 | WebRequestsTest、cookieRotationIgnoresLateResponseAfterReauthorization、webKeepaliveAndSessionReplacementCannotChangeUid |
| `http/video.dart:137–202,239–303`、`utils/accounts/api_type.dart:66–109` 移动推荐带应用签名，视频按类型取流 | `Community.kt`、`MobileAuth.kt` 移动 REST 只开放签名的推荐读请求。普通、HTML5、影视、预览及 DASH 自检使用视频用途的 Web 会话 | 支持移动推荐的客户端才使用此入口。仅 Web 和游客保留网页推荐。移动卡片仅接收可识别的普通视频，不移植固定设备身份或伪造反馈轨迹 | qrThroughNavAndEncryptedRestart、routesPersistAndOneSidedLogoutKeepsOtherUsers、WebRequestsTest |
| `grpc/dm.dart:9–24`、`grpc/url.dart:18`、`grpc/grpc_req.dart:15–102`、`utils/accounts/grpc_headers.dart:52–85` 及 `grpc/bilibili/metadata*.dart` 与 metadata 子目录定义消息字段 | `DeviceInfo.kt`、`MobileDanmaku.kt` 使用实际包版本、系统、品牌、型号、网络、语言和时区。匹配授权才带用户元数据。大于 64 字节压缩，验证响应大小、状态头、尾部和业务详情 | 不复制上游 appId、设备标识、渠道或固定网络。移动游客不带 Web Cookie。错误不会重放为另一个账号，Web 分段备用遵守原有预算 | MobileLeaseTest、MobileDanmakuTest、sameCidRealRequestBuildersAndFakeWireResponses、RecoveryTest |
| `http/live.dart:84–107,158–170`、`pages/live_room/controller_mixin/dm_stream.dart:40–56` 先 WBI 取流，独立取房间 token 再连接 | `Discovery.kt`、`LiveChat.kt` 使用主账号查询房间、取流和弹幕凭据。仅向校验后的聊天主机发送房间握手。直播推荐列表走推荐用途，关注列表走主账号 | 上游房间弹幕使用 heartbeat 身份。本项目固定主账号，确保房间 UID、握手与发送一致。媒体连接不附用户授权 | routesPersistAndOneSidedLogoutKeepsOtherUsers、RecoveryTest 的签名地址、线路、渐变及重试回归 |
| `pages/login/controller.dart:695` 起、`utils/accounts/api_type.dart:6–126`、`utils/accounts.dart:73–89` 有主账号、心跳、推荐、视频及匿名 | `AccountSettings.kt`、`ViewingProgress.kt`、`Library.kt`、`HomePage.kt`、`AppWindows.kt` 绑定用途。切换时失效旧请求所有者、清理动态和私信投影、重建订阅、结束旧播放。进度、本机历史按历史账号，搜索和推荐缓存按推荐账号 | 主账号负责互动和弹幕发送。普通弹幕读取跟随视频，字幕和进度共用历史账号的 player 数据。取流与历史不同账号时忽略取流携带的进度。公共无身份资源继续公共读取 | AccountIntegrationTest、ViewingHistoryTest、ProgressAndSpaceTest、WebRequestsTest |
| `pages/setting/view.dart:209–275`、`http/login.dart:513–527` 可选本机删除或带 CSRF 服务端退出 | `Session.kt`、`AccountSettings.kt` 分开本机移除、网页退出、移动撤销。Web 退出只在返回成功时移除网页凭据。失效不改派到其他账号 | 未找到可直接用于本应用的移动续期或撤销协议。无通道不发送请求，提示重新授权或在官方账号设置中管理 | matchedRenewalSurvivesRestartAndMobileRevocationIsSeparate、MobileLeaseTest 的并发、失败退避、错 UID 及迟到拒绝 |

## 使用与接入

在“我的 → 设置 → 账号与用途”添加、重新登录或切换账号。首次添加新 UID 会切换主账号。其他用途默认跟随主账号，也可固定到已保存账号或匿名。移除固定账号后，对应分配会变为匿名。移除只清除本机登录凭据与用途关联，本地观看记录按 UID 保留。网页检查通过 nav 独立验证，登录 Cookie 更新时写回加密存储。检查网页状态不会换发移动令牌。

具备资质的应用构建需让自己的 Application 实现 `MobileProvider` 并提供 `MobileClient`。由受信实现提供获批的 appKey、mobiApp、localId 和签名能力。签名回调接收按字段名排序、逐项 URL 编码且含时间戳的查询，返回协议要求的 32 位十六进制签名。不得把其他应用的密钥、固定设备身份或签名服务地址写进项目。签名输入可能含授权信息，禁止记录或发送到未经批准的服务。

仅在明确获准时打开 dm、feed。仅为同一签发方和客户端接入 renew、revoke。续期应返回经签发方确认的新凭据和绝对毫秒到期时间，明确失效抛出 SignedOut，暂时性失败退避。撤销仅在服务端确认成功后返回。当前无默认续期或撤销地址，不将公开 OAuth 令牌用于上述 API。

## 验证范围

本地服务由 OkHttp 拦截器返回合成数据，时钟和存储由测试注入。固定 CID 300、第 5 段，游客 gRPC、授权 gRPC、Web 分别注入 0、1、2 条，解析得到的原始和可显示条数分别为 0/0、1/1、2/2。此差异由夹具设定。另注入 gRPC 16，验证拒绝后没有补发请求，移动凭据单独失效且 Web 保留。

运行 `.\dev.ps1` 构建并跑 Debug 单测，使用同一工作树的 Gradle 环境运行 `.\gradlew.bat --offline test` 覆盖 JVM 测试变体。未安装到设备，未调用真实登录、短信、退出、撤销或写接口。实际签发、真机扫码与眼手交互、Keystore 重启恢复、日本网络下原四个视频同段对比、直播首帧和持续播放均待具备授权和设备后验证。
