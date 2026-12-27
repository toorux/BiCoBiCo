# 账号与鉴权对照

本轮复核以本地 PiliPlus 提交 `72422c2` 为准。早期资料中的链接保留其历史版本。参考位置相对 lib，本项目位置相对 app/src/main/java/ink/tooru/bicobico。

扫码和手机验证码都要求本次响应提供同一 UID 的网页会话、移动访问令牌及刷新令牌。网页 nav 校验通过后才整体保存。客户端配置缺失或无效时禁止新增登录，保留已有会话和访客访问。真实签发权限须由服务端确认，客户端配置值不得写入测试、日志、文档或提交。

## 调用链与证据

| PiliPlus 文件与行为 | BiCoBiCo 实际路径 | 差异及依赖 | 本地测试 |
|---|---|---|---|
| `pages/login/controller.dart:504–665`、`http/login.dart:95–150,267–326,369–381` 发送短信、获取公钥、提交验证码，读取 token_info 和 cookie_info | 发码成功后计时，提交时获取公钥并生成 dt，校验 Cookie、移动令牌与 nav 的 UID | 人机验证由用户完成，额外账号验证未完成时停止 | AccountIntegrationTest 覆盖合成 1024 位 PEM、慢验证、拒绝、过期、重启与消费 |
| `http/login.dart:34–69`、`http/api.dart:623–628`、`utils/app_sign.dart:7–53` 使用签名的 TV 二维码生成及轮询 | `MobileAuth.kt` 用固定 HTTPS 路由、签名查询和 POST。扫码申请与轮询使用 `LOCAL_ID` 或默认 `0`，短信仍使用既有的 BUVID、LOCAL_ID 或安装标识。支持顶层与 token_info，检查有效期、移动 UID、DedeUserID 与 Web nav。扫码绑定原会话和单调时钟，刷新或取消会作废旧票据 | 需本应用可用的签名与 TV 授权。身份一致性依赖可信签发响应及独立 Web 验证，未证明服务端接受移动令牌 | qrThroughNavAndEncryptedRestart、incompleteStaleExpiredOrMismatchedNeverReplacesOwner、扫码本地标识与自动双凭据回归 |
| `utils/accounts/account.dart:49–143,253–297`、`utils/accounts.dart:29–49,73–89` 用 Hive 保存账号和用途。refresh 恢复映射、激活设备 | `Accounts.kt`、`Session.kt` 沿用 noBackupFilesDir、Android Keystore 和 AES-GCM。版本 2 整体加密，AtomicFile 替换，原格式先验证。解密或迁移失败保留原文件，显式清除需要确认 | 上游恢复映射本身不续期。本应用在恢复后检查当前账号的移动凭据。JVM 用临时测试密钥和内存盘，Android Keystore、断电恢复需设备验证 | webSmsAndMigrationOnlyPublishAfterSuccessfulWrite、restoreDropsSplitBindingsAndInactiveLogoutKeepsCurrentUser |
| `utils/accounts/account_manager/account_mgr.dart:43–100,182–240` 选择账号、区分 Web 和 App、回写 Cookie | `WebRequests.kt`、`Session.kt`、`Accounts.kt` 分账号维护 WBI、用户 Cookie 和 CSRF，按固定域、端口和路径发出。云端轮换会话时重查 UID，旧响应失效 | 仅保存站点根作用域的白名单登录 Cookie。忽略更窄作用域，不扩大到其他主机。客户端上下文独立获取。禁止携带身份跟随重定向 | WebRequestsTest、cookieRotationIgnoresLateResponseAfterReauthorization、webKeepaliveAndSessionReplacementCannotChangeUid |
| `http/video.dart:137–202,239–303`、`lib/models/home/rcmd/result.dart:14–68` 移动推荐带应用签名并独立解析移动卡片，视频按类型取流 | `Community.kt`、`MobileAuth.kt`、`MobileRecommendations.kt` 移动推荐使用签名 GET。解析 `card_goto`、`player_args`、`param`、作者、封面、播放量、弹幕量、`can_play`、广告与 `ad_info:null`，缺失 BV 时由有效 aid 生成，并保留普通 Web 卡片兼容。普通、HTML5、影视、预览及 DASH 自检仍使用当前账号的 Web 会话 | 移动卡片坏项隔离并去重，不移植固定设备身份或伪造反馈轨迹。推荐仅对瞬时传输错误有限退避，回退限定为当前账号的 Web 会话 | MobileRecommendationsTest、AccountIntegrationTest 的请求元数据、重试、回退、分页缓存与账户隔离、qrThroughNavAndEncryptedRestart、restoreDropsSplitBindingsAndInactiveLogoutKeepsCurrentUser、WebRequestsTest |
| `grpc/dm.dart:9–24`、`grpc/url.dart:18`、`grpc/grpc_req.dart:15–102`、`utils/accounts/grpc_headers.dart:52–85` 及 `grpc/bilibili/metadata*.dart` 与 metadata 子目录定义消息字段 | `DeviceInfo.kt`、`MobileDanmaku.kt` 默认使用安卓手机版协议、本机系统、品牌、型号、网络、语言、时区和已配置的可选应用标识。补齐 Device、Metadata、Fawkes、trace、locale 与授权头。匹配授权才带用户元数据。大于 64 字节压缩，验证响应大小、状态头、尾部和业务详情 | 默认应用编号 1、渠道 master，显式配置优先，保留真实设备与网络。游客、移动账号与 Web 分段备用相互隔离。错误不会重放为另一个账号，Web 分段备用遵守原有预算 | MobileLeaseTest、MobileDanmakuTest、sameCidRealRequestBuildersAndFakeWireResponses、RecoveryTest |
| `http/live.dart:84–107,158–170`、`pages/live_room/controller_mixin/dm_stream.dart:40–56` 先 WBI 取流，独立取房间 token 再连接 | `Discovery.kt`、`LiveChat.kt` 使用主账号查询房间、取流和弹幕凭据。仅向校验后的聊天主机发送房间握手。直播推荐和关注列表均使用当前账号 | 上游房间弹幕使用 heartbeat 身份。本项目固定主账号，确保房间 UID、握手与发送一致。媒体连接不附用户授权 | restoreDropsSplitBindingsAndInactiveLogoutKeepsCurrentUser、RecoveryTest 的签名地址、线路、渐变及重试回归 |
| `pages/login/controller.dart:695` 起、`utils/accounts/api_type.dart:6–126`、`utils/accounts.dart:73–89` 有主账号、心跳、推荐、视频及匿名 | `AccountSettings.kt`、`ViewingProgress.kt`、`Library.kt`、`HomePage.kt`、`AppWindows.kt` 使用同一当前账号。切换时失效旧请求所有者、清理动态和私信投影、重建订阅、结束旧播放。进度、本机历史、搜索和推荐缓存均跟随当前主账号 | 互动、弹幕收发、取流、字幕和进度均跟随当前账号。公共无身份资源继续公共读取 | AccountIntegrationTest、ViewingHistoryTest、ProgressAndSpaceTest、WebRequestsTest |
| `pages/setting/view.dart:182–282`、`http/login.dart:513–527` | 选择账号后可仅在本机退出，或按账号提交 `/login/exit/v2`，只移除成功的账号 | 两种操作都会移除对应账号在本机的两份授权，未调用额外的移动令牌远程撤销接口 | logoutRemovesOnlySuccessfulAccountsAndLocalExitMakesNoRequest |

## 使用与接入

推荐、搜索、观看历史、播放进度、视频取流、弹幕和互动统一使用当前账号。恢复版本 2 的旧配置时只读取 `roles.MAIN`，未设置或为 0 时保持匿名。重新写入时移除 HOME、HISTORY、VIDEO，保留所有已保存的账号和各自的凭据。匿名时不借用任何账号。

登录或切换账号后首次进入首页会获取新推荐。正常启动仍遵循“启动时自动刷新首页”选项，关闭且存在该账号的有效缓存时优先使用缓存。手动刷新保持头部插入，以 BV 号去重，新卡优先，最多保留 200 条。翻页追加到列表末尾。推荐排序来自服务端。移动推荐开启且当前账号有匹配的安卓手机版授权时，首页在该账号的存储中使用独立的 `homeRecommendations_android` 缓存，避免混入旧客户端的列表。开启进度同步时，普通视频从第一个有效播放秒开始上报，播放期间每隔 5 秒检查一次，暂停、关闭或结束时同步变化的进度。连续观看模式仍遵守用户设置的历史记录门槛。诊断事件区分缓存、移动端、网页端、游客、移动回退和同步结果变化，不写入账号或视频标识。

观看历史按云端游标分页。还有下一页时，暂不插入早于或等于当前页最早时间的未匹配本机记录。相同分集和上报进度保留云端条目，本机时间较新时只更新时间。列表合并不改变云端分页游标。

视频卡片的「匿名播放」只作用于本次播放器会话。取流和用户主动发起的互动继续使用当前账号。匿名会话从头播放，不读取续播位置，不写本机观看历史，也不发送进度心跳。播放器内切分 P、选集、打开相关推荐和自动连播延续这个选择。从首页或用户主页正常打开视频后恢复普通播放规则。

单条删除对照 PiliPlus 2.2.1（`217fb54`）的 `pages/history/controller.dart`、`http/user.dart`、`utils/accounts/account_manager/account_mgr.dart` 和 `utils/accounts/account.dart`。云端卡片保留 `history.business` 和顶层 `kid`，即使合并后显示本机进度也使用原记录的删除标识。确认后向 `/x/v2/history/delete` 发送一次表单 POST，包含 `kid=<business>_<kid>`、`jsonp=jsonp` 和当前网页会话的 `csrf`。请求使用该会话的 Cookie、基础请求头及同一用户的 `x-bili-mid` 和 `x-bili-aurora-eid`，不携带移动令牌。仅在业务码为数字 0 后移除对应的本机记录和待同步进度。关闭自动同步仍可主动删除。登录后从「本机历史」或未附带删除编号的卡片删除时，先读取当前账号的历史列表，按投稿、剧集或直播间的标识匹配。未匹配、缺少有效编号、查询超时或删除失败时保留本机数据。只有游客自己的记录允许直接在本机删除。

在设置页选择“切换账号”，可添加账号或重新登录。选择一个账号或匿名，点击“确定”后统一用于所有功能。点击“取消”放弃本次选择。切换列表预选当前账号或匿名。扫码或短信登录成功后，所有功能统一使用刚登录的账号，直接进入“我的”个人主页，保留其他已保存账号。只有主动选择“切换账号”才显示列表。取消、失败和启动恢复不会触发这次跳转。退出或过期的网页账号须先重新登录才能选用。移除当前账号后进入匿名状态。在设置页点击“退出登录”并选择账号。“仅在本机退出”不发送请求。“确认”只移除服务器成功退出的账号。两种方式都保留本地观看记录。网页检查通过 nav 独立验证，登录 Cookie 更新时写回加密存储。检查网页状态不会换发移动令牌。

### 登录升级提醒

当前账号有可用的网页会话，但缺少与当前客户端匹配的移动授权时，在主窗口可见且没有播放任务时提示一次。原有纯网页账号和持有旧客户端令牌的账号分别按 UID 记录提示状态，切换到安卓手机版后，旧令牌的迁移提示只显示一次。选择“稍后再说”或取消扫码后，首页头像保留橙点，在“我的”和切换账号列表中仍可重新登录。登录成功后按实际登录的 UID 更新，其他账号的提醒状态不变。

匿名、网页会话已失效、无法新增登录时不弹窗。移动令牌续期期间保留原有处理逻辑。明确撤销移动授权时在加密账号记录中写入 `mobileRevoked`，防止重启后误判为旧版登录。历史记录中没有这个标识、也没有移动令牌的账号按旧版登录处理。

### 移动授权配置

直接填写受 Git 跟踪的 [app/src/main/assets/mobile-auth.properties](app/src/main/assets/mobile-auth.properties)，使用 UTF-8 Java properties 格式，等号后填值，不加引号。无需本地覆盖文件。**提交后仓库读者可从 Git 历史获取配置，APK 持有者也能解包读取配置。** 构建目录和缓存可能保留副本。仅在签发方允许客户端内嵌和相应分发范围时使用，禁止使用其他应用的身份或密钥。若签发方要求密钥保密，请保持空值。

| 字段 | 用途 |
|---|---|
| `APP_KEY`、`APP_SECRET` | 本应用获批的同一对客户端凭据。密钥只用于本地签名，不作为请求字段发送 |
| `MOBI_APP` | 可选。缺失、空值或纯空白时默认使用安卓手机版 `android`。显式值用于登录、续期、推荐、反馈及带身份的移动弹幕。去掉首尾空白后须以 ASCII 字母或数字开头，只含字母、数字、下划线、点或短横线。非法值停用移动配置，保留已有会话，禁止新增登录 |
| `LOCAL_ID` | 可选。扫码未填时用 0。短信优先使用 BUVID，其次使用此值或安装 UUID |
| `BUVID` | 可选。仅在签发方提供本应用可用的固定设备标识时填写，填写后所有账号共用该设备标识。留空时短信使用 LOCAL_ID 或安装 UUID，移动推荐和“不感兴趣”按当前账号生成独立标识 |
| `CHANNEL`、`APP_ID` | 可选。安卓手机版默认渠道 `master`，应用编号 `1`。显式配置优先。其他客户端的默认值见下文 |

只需填写 `APP_KEY` 和 `APP_SECRET` 并重新构建即可启用移动能力，无需另改代码。登录页只保留默认选中的“扫码登录”和“手机验证码”两个入口。两项配置有效时，扫码初始化、刷新、超时重试、从验证码切回、添加账号与重新登录都自动申请并校验同一 UID 的网页和移动凭据。任何一步失败都返回明确状态，不静默当作两套授权成功，也不重复发码或重复登录。短信入口在用户提交时取公钥。扫码和短信共享独立的内存游客上下文，只携带匹配域和路径的游客 Cookie，不继承已登录账号。登录保存成功后更换游客上下文，旧响应只能写回旧上下文。初始化失败后，仅在用户下次独立申请二维码或短信时再尝试初始化。每轮安全验证后更新短信会话标识。请求结果不明时不重发，二维码仅在原有效期内对短暂故障退避。配置缺失时两个入口均提示无法新增登录。请确认密钥对获准使用当前标识，否则按签发方要求覆盖。真实登录还需相应的 TV 扫码或移动短信权限及服务端签发双凭据。配置不会自动转换已有 Web 账号。

### 客户端标识逐路径复核

`SpatialApplication` 从资产创建 `AssetMobileProvider`，仅在配置解析时确定默认值。`Account(context)` 取得同一 `MobileClient`，令牌按 APP_KEY 和生效的 MOBI_APP 共同隔离。显式填写默认值和留空可以恢复同一授权。换成其他标识或其他 APP_KEY 后，原移动凭据不会被用来续期、获取推荐或读取弹幕。Web 会话和当前账号选择保留，新的移动身份需要重新登录。

| 固定版 PiliPlus 代码 | 本应用默认与覆盖行为 |
|---|---|
| `http/login.dart:34–63` | 扫码申请使用生效的 `mobi_app` 和 Android 平台。申请与轮询共用 `LOCAL_ID`，未配置时为 `0`。轮询带原授权码和签名公共参数 |
| `http/login.dart:21–31,95–136,267–311`、`pages/login/controller.dart:504–665` | 短信发码、挑战接续和验证码提交使用同一 `mobi_app`。默认请求头 `app-key` 为 `android`，区号由用户选择 |
| `http/login.dart:85–86,369–370` | 公钥 GET 和补充验证注册 POST 使用当前客户端请求头和隔离的游客 Cookie，不附加短信表单或用户令牌 |
| `utils/app_sign.dart:7–53`、`utils/accounts/account_manager/account_mgr.dart:55–76` | 先确定本次请求字段再排序、编码和签名。签名参数 `appkey` 来自 APP_KEY，与表示客户端标识的 `app-key` 请求头分开 |
| `http/constants.dart:5`、`http/api.dart:5–6`、`http/video.dart:137–187` | 推荐使用 `GET https://app.bilibili.com/x/v2/feed/index`。默认查询参数 `mobi_app` 和请求头 `app-key` 均为 `android`，不填固定指纹或会话占位值 |
| `utils/accounts/grpc_headers.dart:16,60–81`、`grpc/dm.dart:9–24` | 带身份的移动弹幕在 Device 和 Metadata 中使用同一标识，平台仍为 Android。保留本机设备信息，游客不携带登录标识或令牌 |
| `utils/accounts.dart:38–48`、`utils/accounts/account.dart:61,116–142` | 上游恢复用途并保存刷新令牌，未找到对应换发调用。本应用启动恢复和按需续期均检查所属客户端，续期表单使用同一标识。协议依据及限制见下文 |

协议版本由 `MobileProtocol.kt` 统一提供，独立于 PICO APK 版本。安卓手机版默认构建号 `8430300`、统计版本 `8.43.0`、应用编号 `1`。显式指定 `android_hd` 时沿用兼容配置 `2001100`、`2.0.1`、`5` 和原公共请求头。其他自定义客户端使用本应用构建号和版本，应用编号由配置指定。客户端标识不会改变签名凭据或签发方授予的权限。

手机验证码没有额外开关。收到发码凭证后开始计时。发码与验证注册的等待只控制发码，公钥和登录请求的等待只控制提交。提交时取公钥，获取或解析失败允许保留原票据重试。移动端首次发码不预先请求挑战，只有明确返回验证要求且无发码凭证，才由用户在验证窗口完成后接续原会话。重复挑战、取消、票据过期或第三次验证后仍要求验证时停止。已取得发码凭证或发送结果不明时不会自动重发，也不会转交网页接口。60 秒倒计时由账号会话持有。换号、换区、退出界面、切换账号会使旧票据失效，发码成功后五分钟过期。验证码提交结果不明时不重复提交。短信登录接口明确返回非零业务码时，保留有效发码凭证，显示服务端原因，用户可在登录等待结束后手动更正重试。登录失败不会触发自动提交。参照 PiliPlus lib/pages/login/controller.dart:504–542 和 lib/http/login.dart:306–324。

### 移动推荐的签名与覆盖

未指定固定 `BUVID` 时，移动推荐和“不感兴趣”使用相同的账号级设备标识。其格式参考 PiliPlus 的 `LoginUtils.generateBuvid`，由本应用的安装 UUID 和本次请求令牌的 UID 稳定派生。同一安装中，分页、重试、续期、重启和切回原账号会复用原值。切换账号会更换标识。扫码和短信仍按各自的登录规则选择标识。游客和网页回退不携带该推荐标识，诊断不记录标识值。

对照 PiliPlus `8800b6e` 的 `LoginAccount.headers`、`AccountManager.onRequest` 和 `IdUtils.genAuroraEid`，移动推荐和“不感兴趣”请求用同一份令牌提供 `access_key`、`x-bili-mid` 和 `x-bili-aurora-eid`。后两项仅在专用移动客户端发送时恢复，排队请求和诊断不保留可见的账号头。游客和 Web 回退请求不附带这两个字段。

首页按首屏来源显示“为你推荐”或“网页推荐”。缓存保存首屏来源，翻页不改变标题。需要升级登录时，旧的移动缓存显示“上次推荐”。诊断包仅保留原有的请求来源与结果事件，不导出推荐列表、观看记录或作者匹配统计。

`MobileApi.feed` 先校验令牌归属和有效期，再用同一客户端的 `mobi_app`、`access_key`、`appkey` 和时间戳等字段签名。推荐和“不感兴趣”共用当前账号的移动身份。旧 `android_hd` 授权无法直接用于 `android`，切换客户端后保留网页会话，重新登录当前账号即可申请新的移动授权。

回归测试使用合成数据。`AccountIntegrationTest` 覆盖多个旧账号恢复、逐个重新登录、切换及缓存隔离。`MobileRecommendationsTest` 覆盖设备标识稳定性、不同账号隔离和投稿卡片的顺序。推荐结果由服务端决定。

### 推荐、弹幕和登录边界

1. 移动卡片优先按 `card_goto` 和 `goto` 判断，排除广告、番剧、直播和不可播放项。其他样式只有明确可播放、`player_args` 有有效的 aid 与 cid，并且目标为 `av` 或视频链接与 aid 一致时，才作为普通投稿保留。若附带 BV 号，还须与 aid 一致。按服务端顺序去重，不根据本机历史调整排序。
2. 移动推荐只读 GET 在瞬时传输错误时最多请求三次，退避为 500 毫秒和 1000 毫秒，收到 502/503/504 不重放，每次重新生成时间戳和签名。`Retry-After`、429、412、400、403、451 及 `-412`、`-403`、`-352` 等限制不重试，不转换成绕过请求。移动路径仍失败时只回退到当前账号的 Web 推荐。Web 会话不可用则停止。取消与切号会使迟到结果失效。空首屏或异常结构不会缓存成成功页，分页的真实空尾可以结束。公钥 GET 的瞬态重试也沿用有限次数。保留差异是本应用不共用上游全局拦截器、不伪造设备或用户轨迹，也不绕过服务端限制或重放写入、发码与换令牌请求。
3. 推荐使用 `device=phone`，`device_name` 使用真实设备型号。语言和网络取自设备。短信、推荐和带身份的弹幕共用客户端协议版本。
4. 弹幕 gRPC 补齐 Device、Metadata、Fawkes、trace、locale、压缩接受与授权头，并携带可用的应用标识、渠道、BUVID 和环境值。游客、移动账号与 Web 分段备用分别构造请求，不混用 Cookie 或访问令牌。渐变、首屏填满、未播放段落滚动续载、临时缓存和直播线路保持原有调度。
5. 扫码申请与轮询共用 `LOCAL_ID`，默认值为 `0`，显式配置时两处一致。短信会话继续按既有 BUVID、LOCAL_ID 或安装标识生成独立输入，不误用扫码默认 `0`，也不改写续期和推荐的身份归属。短信登录按发码、人机验证、公钥检查、生成请求、登录返回、账号校验和保存账号分阶段提示，只把固定阶段、类别和数字业务码写入诊断。保留差异是生产环境没有获批的远端撤销入口，续期和真实双凭据签发仍由实际服务端验证，本应用不提取第三方密钥、用户令牌或伪造身份。

### 短信协议核对

- 同一号码重发时，只有确认请求未发出且原票据仍有效才可继续使用旧验证码。换号、退出、切换账号、取消或结果不明都会阻止恢复旧票据。
- 发码按钮检查发码与备用验证注册端点，以及成功发码后的 60 秒倒计时，提交按钮只检查公钥与登录端点。计时使用单调时钟，成功响应中的 Retry-After 约束后续请求，当前授权仍按业务码和凭据校验处理。
- 新登录必须同时校验本次签发的 SESSDATA、bili_jct、DedeUserID、同 UID 的令牌对和网页身份。过期的可选 sid 与 DedeUserID__ckMd5 不保存。

- 对照 `common/dial_prefix.dart` 和 `pages/login/view.dart:391–497`，将上游引用的公开区号表按区号和地区名整理为 [215 项本地清单](app/src/main/assets/dial-prefixes.txt)。无需联网读取。保留相同区号下的不同地区，支持中文名和数字搜索。文件不可用时保留大陆、日本、港澳台和美国。发码与登录均用所选区号。号码和验证码保留全部 ASCII 数字，包括日本号码的前导 0。按上游只检查非空，长度和号段由服务器判断。切换地区保留号码，撤销旧票据。
- 对照 `pages/login/controller.dart:123–195,504–665`，处理 -105 及成功响应中的验证地址。只解析受信 HTTPS 地址里的注册参数，不加载返回地址。参数缺失时用固定的安全中心接口取得注册信息。人机验证由 `VerifyActivity` 交给用户完成。手机号、验证码与验证证明只进入表单。
- 对照 `http/login.dart` 和 `http/init.dart`，短信发码和登录沿用 `device=phone`，`device_name` 保留 PICO 真实型号。系统语言和安装标识来自本机。
- 对照 `utils/login_utils.dart:113–134` 和 `utils/utils.dart:18–27`，应用进程内生成随机设备标识。按本地标识与毫秒时间生成会话摘要，每次完成挑战后重新生成，同毫秒内保证递增。公钥 GET 仅在瞬时网络故障或 502/503/504 时额外尝试一次。公钥兼容 PEM 包装和裸 Base64 的 X.509 SubjectPublicKeyInfo，但都交给标准库解析。仅短信 dt 接受服务端 1024 位或至少 2048 位公钥。用 SecureRandom 生成 16 位小写字母数字串，经标准 RSA/PKCS1 加密、Base64 和组件编码后作为 dt。签名排序及编码沿用 `utils/app_sign.dart` 的规则。对短信 POST、验证码提交和令牌轮换禁用传输重试。

账号设置不展示移动端推荐和弹幕身份开关。已有偏好保持不变。未设置时，有对应移动授权的当前账号默认使用移动推荐和带身份的移动弹幕。匿名身份不借用其他账号的令牌。

Android 将文件作为 asset 打包。`SpatialApplication` 实现 `MobileProvider`，首次取用时由 `AssetMobileProvider`（`data/MobileConfig.kt`）读取配置并创建 `MobileClient`。`Account(context)` 据此设置 `supportsMobile`。`MobileApi` 将带秒级时间戳的字段按名称排序并逐项编码，签名回调按协议计算查询串与密钥的 UTF-8 字节的 MD5，返回小写十六进制。签名输入可能含授权信息，禁止记录。收到二维码后开始计算有效期。移动扫码正常间隔为 1 秒，等待上次请求完成，瞬时故障退避至多 8 秒，服务端指定的等待时间优先，原有效期最多 180 秒。

上游 `pages/login/controller.dart:675–691` 保存账号并提供用途选择，`utils/accounts/account_manager/account_mgr.dart:44–94` 分流 gRPC、移动签名请求和 Cookie。这里沿用已有账号设置和加密存储，先核对移动 UID、Cookie 与 Web nav 再提交。推荐、普通弹幕和直播房间均使用当前账号。移动推荐只支持已授权的登录账号，未复制上游固定设备参数、标识或全局拦截器。

### 移动续期与恢复

固定版本的 `utils/accounts.dart` 负责恢复用途，`utils/accounts/account.dart` 保存刷新令牌。未发现其实际调用移动续期接口。生产实现另参考 [bilive_client 的 refresh 和凭据更新](https://github.com/bilive/bilive_client/blob/master/bilive/lib/app_client.ts#L940-L958)。这是公开客户端实现，未获得签发方对本应用的实服确认。短信协议也可参见[公开接口整理](https://github.com/pskdje/bilibili-API-collect/blob/main/docs/login/login_action/SMS.md)。

`MobileLease.acquire` 在有效期不足或等于 60 秒时，使用当前客户端签名向固定的 `passport.bilibili.com/x/passport-login/oauth2/refresh_token` 提交一次表单。只使用同一账号的移动凭据，不把 Web Cookie 带入移动请求，不用刷新响应替换网页账号。恢复时仅检查当前账号，后续由推荐和带身份弹幕按需检查。相同会话并发请求共用互斥锁，成功后同步更新访问令牌、刷新令牌和有效期，检查 UID、客户端归属及返回的用户 Cookie 标识。

提交前把待确认状态写入加密账号存储，成功后通过 AtomicFile 整体替换。若本地落盘失败，当前会话只重试保存新凭据。明确限流时退避并尊重 Retry-After。响应丢失、账号不符、过时响应或进程中断时禁止重放，保留 Web 登录并提示重新授权。明确失效时清除对应移动凭据。生产配置未接入独立的远端撤销操作。实际签发、轮换、跨端撤销与服务端设备校验仍需获批环境验证。

## 验证范围

`AccountIntegrationTest` 以合成输入流代替 Android AssetManager 文件读取，沿用生产配置解析、签名、账号和请求代码。覆盖缺文件、空白、单项、仅密钥对、默认和显式标识、非法覆盖、跨客户端恢复隔离、自动本地标识、国际区号、追加挑战、迟到回调、结果不明、过期和完整授权。新建回归覆盖默认扫码、无配置阻止新增登录、不完整配置、短信、合成 162 字节 SPKI PEM 的登录请求、双凭据保存与重启消费、刷新切换、显式配置失败不降级、推荐参数和头部、瞬断与限制状态、有限退避、同账号 Web 回退、取消和切号。`MobileRecommendationsTest` 使用上游形态与本项目兼容形态的本地合成响应，覆盖缺 BV、作者与计数、`can_play`、广告、`ad_info:null`、坏卡隔离、去重、空首屏和真实分页尾。安全诊断只保存固定阶段、类别和数字业务码，不保存错误原文、登录字段、地址或响应。生产续期使用本地拦截器验证并发、重启、限流、原子写入失败、错 UID、切换账号和拒绝。固定时钟下分别核对申请、轮询、推荐的签名向量，检查客户端密钥不会进入请求和对象文本，磁盘不保存明文令牌。测试不读取开发者填写的配置。

本地服务由 OkHttp 拦截器返回合成数据，时钟和存储由测试注入。固定 CID 300、第 5 段，游客 gRPC、授权 gRPC、Web 分别注入 0、1、2 条，解析得到的原始和可显示条数分别为 0/0、1/1、2/2。此差异由夹具设定。另注入 gRPC 16，验证拒绝后没有补发请求，移动凭据单独失效且 Web 保留。

运行 `.\dev.ps1` 构建并跑 Debug 单测。如需覆盖所有 JVM 测试变体，可在同一工作树的 Gradle 环境运行 `.\gradlew.bat --offline test`。本轮 `testDebugUnitTest` 共 53 个套件、472 项，0 失败、0 错误、0 跳过。共存测试包使用隔离工作树临时 Gradle 配置把 debug 的 applicationId 后缀设为 `.apitest9`，保留 Kotlin namespace、组件类和 provider authorities，测试包与正式包并存。临时覆盖文件不进入提交，生产包名也不因测试构建改变。实际签发、真机扫码与眼手交互、Keystore 重启恢复、海外网络下原四个视频同段对比、直播首帧和持续播放仍需在获批设备与授权范围内验证。
