# PiliPlus 网络核对记录

基线为 kettu/9-piliplus-2 的 eb989e9，参考为本地 PiliPlus 72422c2。初始 git status 无改动。首轮表格行号按 78fd139，第二轮表按 6b5c58f，第三轮按 0c19496，旧行为可用 git show eb989e9:对应路径复核。本项目路径相对 app/src/main/java/ink/tooru/bicobico，参考路径相对 lib。

## 覆盖与结论

[清单](NETWORK_INVENTORY.md) 按路径聚合 105 项，另列 36 个传输、加载与分发位置，包含同一请求的构建和入队位置。复扫补录 WatchPage.kt:1041 动态拼接的追番与取消追番，以及 VideoMarks.kt:153 和 CdnTest.kt:79 的入队调用。Danmaku.kt:3 的表情包路径只见于注释。使用 python tools/network_inventory.py 参考源码根目录 可重新生成。扫描查找 Kotlin 字符串、已知动态拼接、独立传输入口、Dart 常量、调用与页面引用。方法与主机按项目分发代码分类。未做全程序数据流证明，无法保证每个动态 URL、SDK 内部请求与条件分支均已枚举。路径命中不等于参数、账号和恢复行为一致。

本次没有在真实账号或设备上复现线上故障。下表为源码确认的可触发差异，测试为本地固定响应或请求捕获。网络样本另列。没有将模拟错误解释为线上故障。

## 可复核的修改

范围与触发条件 | 本项目证据及原行为 | PiliPlus 证据 | 修复与本地验证
---|---|---|---
普通读取和移动推荐收到 502、503、504 | data/Transport.kt:149,188、MobileAuth.kt:424,519 原先重放网关错误，传输失败等待时间也不同 | http/init.dart:231、http/retry_interceptor.dart:15-73、utils/storage_pref.dart:570-574 | 保留收到的 HTTP 状态，可重试传输错误最多再试两次，等待 500、1000 ms。RecoveryTest、MobileRecommendationsTest 验证次数、签名、取消和 Retry-After。AccountIntegrationTest 验证发码一次、公钥连接尝试三次、验证码提交零次
直播取流或弹幕凭据收到网关错误 | data/WebRequests.kt:232-284 与 Discovery.kt:205 原先转成 IOException，可能触发换参数或重连 | http/retry_interceptor.dart:15-54、pages/live_room/controller.dart:137-187 | 保留 503，连接失败使用公共读取策略。WebRequestsTest 校验两个阶段各仅一条请求
私信未读存在时首页漏计 | content/HomePage.kt:179 → data/Community.kt:93 → Session.kt:307 → Accounts.kt:27 原路径未放行，异常被当作 0，计数也缺四个字段 | http/msg.dart:575-604、pages/main/controller.dart:122-160 | 仅放行指定主机及路径，补齐参数和六项私信计数。AccountIntegrationTest 验证 10+21、Cookie、Origin、越界主机及子路径拒绝
回复、提及、点赞有下一页或仅有最新点赞 | data/Messages.kt:96,191-216 与 content/Messages.kt:40,90,159 原来不生成社交通知下一页，忽略 latest，系统通知不足 20 条直接结束 | http/msg.dart:23-85,113-130、pages/msg_feed_top 下 reply_me/controller.dart:19、at_me/controller.dart:18、like_me/controller.dart:36-65、sys_msg/controller.dart:18 | 按 id 和对应时间请求，点赞读取 latest 和 total，以 total 游标翻页，系统通知继续使用末条游标。CommunityTest 验证字段、尾页、重复游标和仅最新点赞。系统通知已读见下方复核
历史列表没有外层 cursor 但末条有 history.oid 和 view_at | data/Library.kt:163-170 依赖外层 cursor 并拼接 business | http/user.dart:86-105、pages/history/controller.dart:59-69,139 | 首屏 type=all、max/view_at 为 0，后续依末条生成。AccountIntegrationTest 捕获首尾页
打开粉丝或关注列表、执行关系修改 | data/Library.kt:199、Community.kt:74、Session.kt:284-307 原粉丝为 followers，缺少排序和关系上下文 | http/fan.dart:14、http/follow.dart:17、pages/fan/controller.dart:32、http/video.dart:706-735 | 改用 fans，分别传 attention 和默认排序，修改关系携带统计、来源和浏览器上下文。AccountIntegrationTest 验证两种 GET、POST 请求头和查询参数
修改收藏夹 | content/VideoActions.kt:78 → data/VideoActions.kt:39 → WebRequests.kt:43,437 原为 deal 和 rid/type | http/api.dart:112、http/fav.dart:639-658、pages/common/common_intro_controller.dart:277 | batch-deal 使用 resources=aid:2，保留增删集合。WebRequestsTest 校验完整编码体、CSRF、来源页和单次写入
分类搜索 | data/WebRequests.kt:431 原来源页只有站点根地址 | http/search.dart:80-90 | 带分类及编码关键词，WebRequestsTest 覆盖空格，特殊保留字符与 Dart encodeFull 的一致性待核
切换直播清晰度或默认线路 | data/Discovery.kt:51,136-203 原把 15000 识别为 HDR，丢弃 15000 和 30000，强改为 10000，并按本地编码与格式重排 | models/common/video/live_quality.dart:6-14、pages/live_room/controller.dart:143,195-243、widgets/header_control.dart:439-460 | 恢复 2K、4K 原画及杜比编号，优先保存的匹配项，其余保留服务器顺序。DiscoveryTest、RecoveryTest 验证质量、线路、地址拼接、解码筛选和切换。实际杜比解码待设备确认
直播关注翻页 | data/Discovery.kt:40-49、content/HomePage.kt:366,395,411 原按 30 条判断结束，缺失状态默认开播 | http/live.dart:252、models_new/live/live_follow/data.dart:20-28、pages/live_follow/controller.dart:18-34 | 每页 9 条，读取 live_count，仅展示在线房间。DiscoveryTest 覆盖缺失状态、离线、重复和总数
发送文字直播弹幕 | data/Catalog.kt:181-188、WebRequests.kt:223 原 URL 表单且缺回复和统计字段 | http/live.dart:40-77 | 使用一次性 multipart，保留签名和两个 CSRF 字段。InteractionTest 与 WebRequestsTest 验证字段、媒体类型及正文不进 URL

旧测试改动依据为上述 retry_interceptor、storage_pref、live_quality、live_room/controller、http/live 的行号。旧版移动推荐测试混合断线与 503，现分别验证两次连接失败后恢复和每种 HTTP 错误仅发一次。公钥失败原断言共三次调用，新断言共四次且独立跟踪每次进度。直播测试分别覆盖缺省顺序与显式偏好，发送测试从 URL 表单断言改为逐项读取 multipart。首次 499 项中公钥旧次数断言失败，调整后重跑。最终结果见 [各测试类统计](NETWORK_TESTS.md)。

## 第二轮调用链复核

条件与影响 | 项目位置及此前行为 | PiliPlus 位置 | 处理及证据
---|---|---|---
Web 首页首刷和刷新 | data/Community.kt:121-124 原按页码取 0、3 或 4 | http/video.dart:78-89 | V8 固定 4，仍递增 fresh_idx。CommunityTest 分三次断言，HomeRecommendationsTest 覆盖缓存恢复。模拟器有 18 张推荐卡
主账号和推荐账号不同 | data/Bili.kt:57,64,114、Discovery.kt:249、Community.kt:156、Session.kt:745 原公开或取主账号 | utils/accounts/api_type.dart:66-100 | 热门、索引、相关、空间投稿由 HOME 发起，读取前后核对会话。AccountIntegrationTest 检查两个 UID 与显式匿名
普通视频和影视播放 | data/WebRequests.kt:39,467-470、EpisodePlayback.kt:41-54 原缺上下文及旧版签名 | http/video.dart:242-340 | 补音量均衡、预加载、位置和签名，WebRequestsTest 检查参数、签名及两版 biz_type。普通视频模拟器进度见下
评论、回复和表情 | data/Community.kt:58,70-77、Session.kt:762、content/Messages.kt:86 原根评论带零值和 plat，楼中楼多传 ps 且缺登录 CSRF | http/video.dart:634-650、http/reply.dart:65-79,144-150 | 根评论测试改为断言完整映射。楼中楼按会话附 CSRF，表情补位置。publicAndSignedReadsKeepRequestContextSeparate 捕获查询，未实发评论
动态、收藏、黑名单 | data/Library.kt:113-117,195,216-224 原上下文不全、收藏排序不同、黑名单按 20 分页 | http/dynamics.dart:273-286、common/constants.dart:46-47、http/fav.dart:52-77、http/black.dart:8-22 | 补特性、来源，收藏按 mtime，黑名单 50 条、jsonp 和 CSRF，翻页阈值同步。动态与黑名单有请求捕获，收藏登录页待验
个人资料与视频互动状态 | data/Session.kt:1065、VideoActions.kt:17 原缺 photo 或仅有 aid | http/member.dart:336、http/video.dart:393 | 个人资料 photo=false，作者空间保留横幅。视频有 bvid 时一起发送。源码复核，真实登录待验
移动授权有效时点赞、取消、投币及移动推荐反馈 | data/Session.kt:850-878、MobileAuth.kt:465-484 原全走 Web | http/video.dart:446,526,572、pages/video/introduction/ugc/controller.dart:290、utils/accounts/account_manager/account_mgr.dart:41-82 | 按用途取得租约，点赞 0、取消 1，投币带 select_like，反馈签名 GET。mobileInteractionsAreSignedOnceByTheAssignedOwner 检查签名、身份隔离、无 Cookie、503 单次。旧会话无租约保留原 Web 路径，不把失败的移动写入改走 Web
系统通知 data 是数组 | data/Messages.kt:213-229、Accounts.kt:31 原归一到 items 后仍只从 system_notify_list 取游标，无法翻页 | http/msg.dart:113-150、pages/msg_feed_top/sys_msg/controller.dart:18-28 | 首屏首条同步已读，末条翻页。systemArrayUsesFirstCursorForReadAndLastForPagination 模拟捕获 31 与 27，未修改真实已读状态
私信回执、免打扰、举报 | data/Session.kt:816-843、PrivateChat.kt:8-13 原统一签名表单 | http/msg.dart:349-360,456-473,615-631 | 回执签名 GET，另两项移除多余签名与不适用字段。chatOperationsSendOnlyTheFieldsForThatEndpoint 检查方法与字段。GET 回执沿用读取重试
直播目录网关错误 | data/Session.kt:317-346,753 原把 HTTP 失败转为连接异常 | http/retry_interceptor.dart:15-54、http/live.dart:225 | 取消单独转换，按公共层保留状态。源码复核与 RecoveryTest，未向真实服务注入错误

旧测试修改依据见各行。除首刷和根评论外，推荐缓存及 Web 请求测试跟随删除未用的 more 形参，新增播放上下文断言。新增五项 AccountIntegrationTest，保留原有用例。没有用单测推断线上故障。

## 前两轮只读样本与构建

本机 PowerShell 未携带登录信息，独立请求 9 个公开路径。热门 20 条、关联视频 40 条、预览 1 张、HTML5 地址 1 条、番剧目录 20 条、直播 index 11 个模块，另有番剧时间表和直播 webMain，均 HTTP 200、业务码 0。游客 nav 为 HTTP 200、业务码 -101。未播放返回媒体，未通过应用端签名或账号链路执行这些探测。

使用工作树 dev.ps1 执行 assembleDebug 和 testDebugUnitTest。默认 JDK 25 不兼容，本次进程指定已有 JDK 21，Kotlin 进程内编译并调高代码缓存，未改持久配置。第二轮 BUILD SUCCESSFUL，1 分 9 秒，43 个任务。XML 汇总 53 类、509 项，失败、错误、跳过均为 0。aapt 确认 ink.tooru.bicobico.debug，版本 1.3.2 (23)，ARM64 包 app/build/outputs/apk/debug/app-debug.apk，90,998,019 字节。SHA-256 为 0521D3914117CA01360B42995D2378EBB4DD4025CCA79EB95CBB7234EC6E7EAE。仅在指定模拟器替换安装独立测试包。

## 第二轮模拟器验收

- 第二轮包游客首页 18 个视频节点，热门 15 个。搜索“科技”返回 17 个，按播放量排序后 18 个。打开视频，480P 播放进度从 0.024762 增至 0.026546，章节、评论和标签可见。节点数仅代表当时可见内容。
- 暂停于 02:28，弹幕面板首次有 11 个时间前缀节点，含播放时间。连续下滚三次后显示到 02:30，播放进度始终为 0.03225497。未据此推断所有分段缓存命中率或颜色正确。
- 第二轮包进入直播，日志显示 requested=10000、actual=250，两组流、六个候选，UI 显示超清，与 pages/live_room/controller.dart:237-242 按实际质量显示一致。此前包已确认画面和手动重连。未验证原画、自动故障切线或实时弹幕收包。
- 较早测试包还看到了番剧七日栏、人气与高分入口、影视筛选，以及动态和我的游客登录入口。未把入口显示计为完整榜单、追番或付费播放通过。设备面板保存在本地 .local/panel-accept5*、latest* 和 verifyScroll* 对应记录，未提交原始内容。

## 第三轮复审与修复

对照 6b5c58f 和参考 72422c2。下列差异由源码及可控测试确认。真实游客场景只记录实际观察，不把模拟 HTTP、认证失败或传输中断当作线上故障。

触发及影响 | 项目位置与此前逻辑 | PiliPlus 证据 | 修改和验证
---|---|---|---
服务器提供 v3 实时弹幕 | data/LiveChat.kt:81-124,142-190 旧认证请求 v2，解析器只解 zlib，遇 v3 不输出 | tcp/live.dart:164-179,278-305 | 认证请求 v3，加入 org.brotli:dec:0.1.2，兼容 v2、无压缩帧，保留解压上限。DiscoveryTest:61,165 覆盖两种压缩及多帧。模拟器认证后收到实时消息，和历史预取分开计数
首台弹幕服务器无法连接，或已认证后断开 | data/LiveChat.kt:130-217、content/WatchPage.kt:211-231 旧流程按 3、6、12 秒延迟重新获取凭据并选单台服务器。认证成功后还立即多发一次心跳，序号恒为 1 | tcp/live.dart:183-205,238-265,307-316、pages/live_room/controller_mixin/dm_stream.dart:30-57 | 一次凭据按序尝试可信主机，打开后不重拨，认证后每 30 秒递增序号。拒绝、取消停止，保留手动重连、TLS 和超时保护。DiscoveryTest:128-180 将固定等待断言替换为实际尝试序列、耗尽、拒绝、取消和已打开后断线断言。未在线注入断网
房间介绍失败时阻塞直播取流 | data/WebRequests.kt:30、Bili.kt:70-75、Discovery.kt:65-97,226-231、content/WatchPage.kt:127-174 原先串行请求 Room/get_info 并先检查开播状态 | http/api.dart:322-323、http/live.dart:84-126、pages/live_room/controller.dart:114,143-157,246-255、models_new/live/live_room_info_h5/data.dart:17 | 改 H5 详情，独立加载取流。房间、主播或观看字段缺失时保留卡片值，开播和权限保留在取流检查。H5 未提供 tags 时显示父分区与分区。匿名真实 H5 返回业务码 0，WebRequestsTest:316-346 断言请求、嵌套数据、可选字段和 503 次数。模拟器可开播
普通弹幕收到网关错误 | data/MobileDanmaku.kt:179-187、content/BulletArchive.kt:110-118,143-151 原把 502、503、504 转成 IOException，导致再请求 Web | http/retry_interceptor.dart:15-54、grpc/grpc_req.dart:54-105、grpc/dm.dart:9 | 保留 HTTP 状态，5xx 标记失败段，避免作为全片身份拒绝。AccountIntegrationTest:375 捕获每种网关码恰好一次、无换端、失败段可见且未全局停止。MobileDanmakuTest 保留传输错误及限流测试
私信会话列表 | data/Messages.kt:193-194,238-246、MobileIm.kt:52-63,165-265 原仅 Web end_ts，另请求用户卡片 | grpc/im.dart:64-74、grpc/url.dart:36、pages/whisper/controller.dart:86-106、widgets/item.dart:65-70,331-343、grpc/bilibili/app/im/v1.pb.dart:4325,4729,4872 | 主账号移动授权走 SessionMain，保留不同类型的普通及置顶偏移、hasMore、摘要、头像、免打扰和未读数。MobileImTest 覆盖多偏移、重复游标和空页。仅显示应用已有的个人会话
私信历史和撤回 | data/Messages.kt:173-191、MobileIm.kt:64-74,99-139 原 Web 每页 30 条 | grpc/im.dart:45-62、pages/whisper_detail/controller.dart:46-58,144-165、grpc/bilibili/im/interfaces/v1.pb.dart:1976,3559 | SyncFetchSessionMsgs 每页 20，旧页携带 beginSeqno=0 和 endSeqno，按末条取游标后过滤撤回控制帧。MobileImTest 检查请求字节、表情、撤回、长整型消息键
私信文字、图片和撤回 | data/Session.kt:814-828、MobileIm.kt:75-94,267-310 原统一 Web 表单 | grpc/im.dart:12-36、pages/whisper_detail/controller.dart:116-136、grpc/bilibili/im/type.pb.dart:2304、im/interfaces/v1.pb.dart:1734,3388 | SendMsg 使用消息类型 1、2、5 和独立 UUID。图片上传仍单独进行。复用 MobileDanmaku.kt:90-119,142-157 的设备、帧、压缩及业务状态处理。AccountIntegrationTest:357,398 检查模拟成功、状态尾部 16、主账号隔离、无 Cookie、503 每接口单次，无 Web 重发。未实发

### 第三轮包回归

通过工作树 .\dev.ps1 执行 assembleDebug、testDebugUnitTest。沿用已有 JDK 21 和进程内编译参数。首次构建离线缓存缺少 Brotli，已用临时 Gradle 任务预取解码库，未改原有离线配置。中途共用编码函数返回类型编译错误已修正。最终 BUILD SUCCESSFUL，1 分 11 秒，43 个任务。[XML 分类汇总](NETWORK_TESTS.md) 为 54 类 520 项，失败、错误、跳过均为 0。

aapt 复核 ink.tooru.bicobico.debug，1.3.2 (23)，ARM64，94,455,313 字节。app/build/outputs/apk/debug/app-debug.apk 的 SHA-256 为 D7243493A62A777A5A6D777566057123C1C0F390D2EBE1ACE2EE8F8C5D76CAA9。仅模拟器替换安装该包。未操作正式包、头显或真实账号。

模块 | 本轮实际观察 | 验证边界
---|---|---
推荐、热门、搜索 | 首页 18、热门 15、科技搜索 17、播放量排序后 18 个可见视频节点 | 节点数不代表服务端总条数，未验实账号推荐
普通视频 | 480P，进度 0.034231 → 0.035595，章节及弹幕入口出现 | 未验全部音轨和分 P
普通弹幕 | gRPC 首段 4992 条，暂停在 03:10，首屏 12 个时间前缀节点含播放时间。三次滚动至 03:16，进度保持 0.041407313，采集窗口仅见一次首段日志 | 实际验证越过进度浏览，未验证跨全部分段或渐变显示
番剧 | 切换高分榜、人气榜、免费。免费剧集进度 0.046726 → 0.064496，打开 55 集列表切到第 2 话，480P 进度 0.042251 → 0.059190。两次首段弹幕分别 17691、17727 条 | 未验证付费剧集
影视 | 电影、电视剧、纪录片、综艺各出现 18 个影视卡片菜单 | 已验证分类切换，未逐一播放
直播 | H5 包请求 10000，实际 250，两组流、10 个候选，认证 v3 后首批实时弹幕 1 条。设置中线路 1 FLV AVC → 线路 3 TS AVC → 线路 1 FLV AVC，每次显示对应选中项及暂停控件 | 切线控件和状态已验，未逐帧验证。较早本轮包另一房间 actual=10000、显示原画，手动重连另有两次取流记录。未断网验证自动切线
动态、我的 | 分别显示登录及未登录入口 | 无真实私信、登录及账号写入，相关验证限于自动化测试

复核依据保存在工作树本地 .local/verify-v3-6.log 和 panel-h5*、panel-final*、panel-epTwo*、panel-delivered*。原始界面数据未加入版本库。调试日志只新增弹幕认证版本和首批计数。

### 独立传输与平台差异

- player/Playback.kt:62-68,138-181 和 CdnSession.kt:11-42 按 Media3 音视频轨道分开维护路由、缓冲和网络记录。参考 utils/video_utils.dart:36-117 有基于设置选择或替换主机的规则。保留服务器签名地址和现有手动线路功能，未证明调度等价。RangeSource.kt:45-78 为 Android 文件描述符分块读取，按 206 和 Content-Range 校验。CdnTest.kt:60-79 独立匿名测速且不自动重定向。见 CdnPlaybackTest 和 ManualCdnTest。
- platform/SpatialApplication.kt:22-28、data/Bili.kt:19-26 为 Coil 与图片客户端，覆盖封面、二维码、相册、预览、分享和导出。参考 common/widgets/image/network_img_layer.dart:82,118、utils/cache_manager.dart:24-27、utils/image_utils.dart:214 用 Flutter 缓存与缩略图。GalleryShare.kt:89-91 使用匿名资源请求。缓存上限、动图与空间交互由本地平台处理。
- data/Subtitles.kt:75-86 与 http/video.dart:929-932 都按字幕地址加载。content/PageTitle.kt:33-41,67-69 的外链标题预览保留公共地址筛选、手动重定向与匿名客户端。data/VideoMarks.kt:117-153 使用摘要前缀和本地匹配，参考 http/sponsor_block.dart:78。平台网络自检见 NetworkProbe.kt:33-71,122-148、ProbeExtras.kt:32-86，未找到等价的完整上游自检流程。

## 保留项与未完成项

- 授权和账号。参考 http/init.dart:40、utils/accounts/account_manager/account_mgr.dart:41-134、utils/accounts/api_type.dart、utils/accounts/account.dart:205。按明确要求保留双授权、账号用途、游客隔离和两个登录入口。data/Session.kt:377,435,724,847,917 与 data/MobileAuth.kt:444 的真实扫码、短信、国际区号、验证恢复、续期及重启需参与验收。区号表为 data/Sms.kt:27 本地快照。验证码脚本已更新，见末节。
- 尚未定位活动实现的四项为影视相关推荐、移动刷新令牌、空间代表作和 AliDNS 自检。未据此删改。登录凭据不向 CDN、外链或其它账号借用。写操作维持单次提交，避免不明确写入被重放。
- 保留 Media3 解码、DRM 和可信地址校验。仅封装或编码不兼容时可尝试 AVC。直播媒体重连见最新复核，弹幕连接独立处理。网络实测未覆盖弱网、跨主机重定向、音轨、分 P、渐变、字幕和头显空间交互的全部分支。
- 直播目录 data/Discovery.kt:15-37、content/HomePage.kt:397-410 仍依赖 Web 分区聚合。PiliPlus http/live.dart:196-242、pages/live/controller.dart:54-110 的移动推荐使用单独的签名、推荐账号和 card_list 分页。现有移动请求仅向 app 和 passport 主机发出，不能据此断言 Web 列表和移动 feed 等价。直播间仍按 ACCOUNT_AUTH.md 使用主账号，参考弹幕握手为 heartbeat 账号。普通弹幕的传输错误、空段复核策略，动态缓存仍有差异。
- 旧会话没有移动租约时保留原 Web 私信。已派发的移动请求不会在同一次操作内重发。移动私信的真实授权、服务端兼容、不同会话类型与可见已读回执待本人验收。本轮没有新增登录入口或仅 Web 登录流程。
- 第三轮后仍需验收短信同 UID 双授权、区号与验证取消恢复、续期失效和重启、多账号用途及切号、关注动态、收藏和历史、稍后再看、消息通知、投币点赞、追番和弹幕发送。第三轮仅执行游客浏览及本地模拟。头显上的空间交互、全景、音轨、清晰度、长时间播放与断网恢复另需真机验证。


## 扫码登录专项验收

- 旧版 content/AccountPage.kt:31-76 在二维码失败后才提供重新获取，没有显示时间。PiliPlus pages/login/view.dart:52-71 常驻刷新按钮，pages/login/controller.dart:76-109 每秒倒计时，180 秒或 86038 终止，正在请求时跳过轮询。现版 AccountPage.kt:31-100 支持有效期内刷新，独立显示倒计时。data/Session.kt:79,381-435,473 保留单调时钟、旧请求隔离及提交前复核。data/MobileAuth.kt:262,277-287 处理服务端状态。保留明确的 Retry-After 等待。
- AccountIntegrationTest.kt:1761-1819 检查换码、旧码失效、时间边界、86038、恢复与已确认状态。按上述 1000 ms 周期将原断线退避断言从 2000 改为 1000，增加期限不变断言。dev.ps1 构建成功，54 类 521 项全部通过。
- 普通 debug 包被工作树本地 Gradle 规则排除移动授权文件，登录页实际提示配置不可用。沿用独立 authcheck9 验收脚本，以本地临时 Gradle 配置在 DSL 最终阶段固定专用后缀，未修改原配置。包名、签名、Provider、配置匹配及原文件未变均通过校验。
- 用户在独立包亲自扫码，应用进入确认用途页，显示网页登录及移动授权已保存。更新独立包后重启，再次确认两项仍在。未改变账号用途。新版本在有效期内点击刷新，前后均有刷新按钮，实拍二维码区域发生变化，随后取消。新版本未再提交第二次登录。未验令牌自然续期或真实服务端 86038。截图与授权文件未提交。


## 账号、动态和直播复核

本轮基线 d3416db，参考 72422c2。更新后的清单覆盖 104 条静态路径、36 个独立调用点。另查 Kotlin 以斜杠开头的路径字面量，补查结果为已有跳过片段地址、图片路径片段与本地系统路径。矩阵中的局部核对和候选均不能视作端到端通过。

触发条件与旧行为 | 参考源码 | 当前实现及验证
---|---|---
输入日本国内号码时旧版截去首个 0，大陆和 +1 另有号段或长度限制，验证码截为 8 位。旧版 data/Sms.kt:11–21、content/SmsLogin.kt:92–108、data/Session.kt:634–636,729 | pages/login/view.dart:393–399,433–440,465–475 过滤数字，pages/login/controller.dart:504–533,546–550,594–595 按非空值原样提交 | data/Sms.kt:11–16、content/SmsLogin.kt:92–109、data/Session.kt:634–636,729。区号表 215 对名称和区号逐条比对。dialPrefixesPreserveSharedCodesValidateNumbersAndFallBack、smsFormPreservesDigitsWithoutLocalLengthOrPrefixRules 验证表单。仅证明输入行为差异，不断言服务端会接受任意长度。
发码成功后若公钥或登录返回 Retry-After 180，过去 61 秒，旧 data/MobileAuth.kt:195–198 仍拦截发码 119 秒 | pages/login/view.dart:480–486、pages/login/controller.dart:517–533,604–614 将发码倒计时与登录分开 | data/MobileAuth.kt:195–198、content/SmsLogin.kt:50–55 各自计时。localLimitPreservesNewTicketWithoutKeyReadOrPost、keyWaitKeepsTicketAndBlocksLoginOnly、rateHeadersDoNotTurnErrorsIntoSuccessfulGrants 验证等待期间不请求被限端点。模拟时间和响应，未发真实短信。
动态请求遭拒后旧 content/AccountPage.kt:342–355 自动等待一次并重发。data/DynamicPages.kt:30–45,108–124 没有等待头时推算 10–60 秒，1 秒头会延长到 1.5 秒 | http/retry_interceptor.dart:15–54、http/dynamics.dart:36–69、pages/dynamics_tab/controller.dart:42–55。HTTP 拒绝返回错误，成功响应 loadNext 才追加翻页 | content/AccountPage.kt:342、data/DynamicPages.kt:30–34,98–114、data/WebRequests.kt:106–110,269–274。保留拒绝和缓存，只记录明确的等待。FeedTimelineTest、ProgressAndSpaceTest 改为验证请求次数、等待边界和手动恢复。服务端等待及在途合并属于本地保留项。
直播读取中断时旧 content/WatchPage.kt:357–358,419–425 在 300 毫秒后换线路，失败三次后不再自动切换 | plugin/pl_player/controller.dart:964–972,1124–1135 重开当前直播媒体，pages/live_room/controller.dart:225–243 和 widgets/header_control.dart:439–460 处理手选线路 | data/PlaybackQuality.kt:141–150、content/WatchPage.kt:242–246,357–360,421–432。Media3 连接及读取错误 3 秒后重建同一媒体，切换或退出销毁旧协程。拒绝及 HTTP 错误不循环重开。保留 Media3 解码和首帧适配，已失败候选不重复使用。RecoveryTest 检查错误分类和等待值，非实网断线验证。
账号设置 | pages/setting/view.dart:182–282，http/login.dart:513–527，pages/login/controller.dart:695–839 | content/AccountSettings.kt、data/Session.kt:1020–1056。按用户要求只有统一选择，仅保留旧视频分配直到明确选择。退出成功后移除对应本地双授权，仅本机退出不发请求，未代用户真实退出。不会远程撤销移动令牌。

旧测试修改依据为上表对应源码。保留原测试覆盖的失败与恢复动作，补查等待结束前后请求数量、两份表单和错误分类。动态及短信异常响应均为有协议依据的模拟条件，不作为线上故障记录。

### 本轮构建与设备记录

- 通过 dev.ps1 重新构建，54 类、527 项通过，失败、错误、跳过为 0。各套件计数见 NETWORK_TESTS.md。两种测试包均校验包名，独立登录包额外验证签名、Provider 和授权资源一致性。未更新正式版。
- PICO 模拟器游客包首页加载，直播列表 76 个控件。打开房间，请求画质 10000、实际 250，2 组流、10 条可用线路，界面显示超清。未进行实网掉线注入，不能据此认定断线重连成功。
- 已登录独立包更新后进入动态、观看历史、稍后再看、我的追番、我的关注、我的粉丝、我的收藏。查询到的页面控件数依次为 70、65、58、54、40、40、37。仅证明页面可达且有内容控件，未逐条核对用户数据、分页或持久化。切换账号 → 添加账号 → 手机验证码，确认只有扫码及手机验证码入口，默认 +86，取消后回到原页面。未发送短信、执行退出、点赞、投币或发送消息。
- 待验收项仍包括真实短信和验证恢复、令牌续期与多账号、远程退出、写操作、直播网络故障及头显。清单内的同功能候选、协议差异和未定位项仍保留原状态。本轮未逐一重放所有路径，未验证所有错误码、并发与异常恢复组合。

本轮 APK 记录（本地未提交构建产物）

- `app/build/outputs/apk/debug/app-debug.apk`，89474380 字节，SHA-256 `0fbd8d6316605976ee9746c4acbf289fb90343b2639cdee03893fa9f88f9293f`。
- `.local/authcheck9/build/outputs/apk/debug/app-debug.apk`，89474915 字节，SHA-256 `d39a2c98008f638345115faaa62816715940788395e5b1663d8b3f921b222de0`。

## 独立真机包与移动授权复核

- 基线 fbfdc05。PiliPlus utils/storage_pref.dart:291–303、pages/rcmd/controller.dart:31–32、http/video.dart:137–189 默认使用 App 推荐。旧 data/Session.kt:216–218 在没有偏好时将移动推荐及弹幕身份设为关闭。移除界面开关后，新安装且完成双授权的账号仍请求 Web 推荐。现有偏好继续优先，未设置且有相应用途的有效移动授权时才默认使用该授权。游客推荐仍用原 Web 分支。
- 参考 grpc/dm.dart:9–23、grpc/grpc_req.dart:59–78、utils/accounts/account_manager/account_mgr.dart:41–59,218–230、utils/accounts/grpc_headers.dart:55–56。登录后普通弹幕默认附账号身份。上游未单列的接口回到主账号，本项目按已有用途隔离使用视频账号。data/MobileDanmaku.kt:167–176 不向 Web 传移动令牌。AccountIntegrationTest.kt:313–356,1551 起覆盖默认值、旧版主动关闭、匿名隔离及实际序列化的请求头。旧用例补入显式关闭的前置条件，关闭时的隐私断言保留。
- 模拟条件。旧 data/MobileDanmaku.kt:183–186,203–205 会把成功的弹幕帧因 Retry-After 直接丢弃，或把尾部等待头当作 429。参考 grpc/grpc_req.dart:65–77 按 gRPC 成功状态解析。本项目改为按当前响应状态解帧，等待只约束后续请求。AccountIntegrationTest.kt:1530–1550 验证响应头和尾部两种位置，未据此推断线上出现过对应组合。
- 直播关注 http/live.dart:250–266、models_new/live/live_follow/data.dart 与 data/Discovery.kt:40–49 均使用 9 条分页、live_status 过滤及 live_count。直播推荐和分区仍有协议差异，见上文。http/live.dart:196–247,267 起使用移动签名、独立设备上下文和 card_list 模型，当前 Web 目录不等价。本轮未把现有移动凭据的发送范围扩展至新主机。
- 独立 ARM64 测试包由本地构建配置调用 dev.ps1，保持项目正式包名与签名配置。已核验包名后缀 .pilitest9、Provider、签名、移动配置存在且与原配置一致。529 项 JVM 测试通过。构建不等于头显验收。

## B3110 短信滑块回调复核

- 用户实测点击获取验证码，滑块通过后显示取消。设备事件显示 20:59:20 打开验证窗口，20:59:26 关闭。旧版本没有结果事件记录，无法据此判断具体回调顺序或字段长度。
- 基线 fce527c 的 platform/VerifyActivity.kt:78–115 使用 embed 模式和 URL 跳转，成功字段超过 512 字符或缺失时直接关闭，onDestroy 再调用 close，导致未完成的结果被当作用户取消。该路径有源码依据，不能据此推断用户的字段确实超长。
- 参考 pages/login/geetest/geetest_webview_dialog.dart:29–52,126–146 和 pages/login/controller.dart:163–184。当前 platform/VerifyActivity.kt:27–49,61–115,158–197 使用 fullpage 和 gettype，bind 模式就绪后打开验证。通过只投递给验证页主框架的消息端口返回三项结果。已取得结果时关闭事件不覆盖成功，缺字段、加载错误和用户取消分开处理，仍由应用持有原挑战令牌。未新增发码尝试或授权步骤。
- AccountIntegrationTest.kt:1983–2017 覆盖成功后关闭、回传完整字段、一次后续请求、缺字段及明确取消。node tools/verify_slider.mjs 离线验证两种加载顺序下共 12 个回调场景。通过 dev.ps1 构建，531 项 JVM 测试通过。无线 ADB 更新 B3110 的独立包成功，已核验安装包哈希和启动。用户已反馈滑块问题解决，未独立核验真实短信和双授权。

## 登录后的账号与页面

- PiliPlus pages/login/controller.dart:675–693 在没有已登录主账号时打开账号切换。按用户最新要求，本项目在首次登录、添加账号和重新登录后均直接打开刚登录账号的“我的”主页。原先无主账号会弹出列表，已有主账号时新增账号仍停留在旧账号。
- data/Session.kt:480–486,496–542 在双授权验证通过后一次保存账号和选择，其他已存账号保留。content/HomePage.kt:173–178,202,349–352 切到“我的”，content/AccountPage.kt:125–145 优先显示个人主页，消费一次跳转。只有主动切换才打开列表。
- AccountIntegrationTest 的旧账号保持预期按此明确要求更新。涉及退出、手动切换的测试显式选回原账号，保留原断言。模拟扫码、短信、重复登录、迟到响应、保存失败及重启，真实登录后的头显页面仍需本人复验。

## 2026-12-25 版本与请求头复审

以 PiliPlus 72422c2 为参考。对测试分支、真机包隔离源码和主工作区分别扫描，均为 105 条路径、36 处独立传输位置。另搜 APK 版本来源、build、统计、User-Agent、gRPC 二进制字段和 URL 拼接。清单最后一列只表示版本字段核查，不能作为每项业务已通过验收的证据。

- 头显登录阶段 4 在 22:05:39 记录业务码 86853，用户看到版本过低。诊断只存数字，无服务端原文。旧 data/Sms.kt:84–89,111 使用 APK 23 和 1.3.2，默认统计可能缺失。现按 http/login.dart:95–136,267–324、common/constants.dart:16–19 发码与提交。单独改哪个字段能解除拒绝尚未证实，须由本人完成短信验证。
- http/login.dart:85–86、http/init.dart:215、utils/accounts/api_type.dart:113–123、utils/accounts/account_manager/account_mgr.dart:41–79,218–225、utils/accounts/account.dart:171、common/constants.dart:29–34。公钥与扫码沿用公共头，短信额外指定 HD UA。账号拦截器最后写入公共 app-key、env、区域。data/MobileProtocol.kt 与 MobileAuth.kt:215–225 分离这两类请求，签名参数和令牌归属不变。旧测试把表单客户端和最终头当成同一值，现分别断言。
- data/MobileAuth.kt:502–553 原默认推荐取设备 APK 版本，http/video.dart:137–187 和 common/constants.dart:23–27 明确使用另一组推荐版本。修正后断言请求头、统计、查询签名、无 Cookie。自定义客户端没有通用上游版本映射，保留其配置。
- data/DeviceInfo.kt:57–97、MobileDanmaku.kt:101–120、MobileIm.kt:292 统一修正弹幕与私信的两个 protobuf 构建号和 UA，包括未配置移动授权的匿名弹幕。依据 utils/accounts/grpc_headers.dart:13–82。MobileDanmakuTest 原断言固定 APK 23，改为解码后检查 2001100 和 2.0.1，同时验证匿名不带令牌。保留 PICO 型号、系统版本和真实网络。
- 移动推荐与 gRPC 差异均是源码和模拟请求确认，没有证据证明它们线上也返回 86853。浏览器、媒体、WebSocket 和图像加载仍使用对应传输栈。影视相关推荐、移动续期、空间代表作、AliDNS 未找到同路径活动实现。旧用途分配下的详情身份、空间空页回退与直播备用目录等差异仍见清单。未替用户发送短信、私信或执行账号写入。

## 当前账号与历史、推荐

按用户最新要求，覆盖 PiliPlus utils/accounts/api_type.dart:7–103 的独立用途分配。此前 data/Accounts.kt:104 优先取各用途保存值。旧 HOME 或 HISTORY 指向其他账号或匿名时，重启后 data/Session.kt:251–253、532 的请求会话及 content/HomePage.kt:170、265、375 的缓存都可能与主账号不同。现在 Accounts.kt:104–108 统一解析主账号，独立 VIDEO 仍有效。前文分用途记录以本节为准。

AccountIntegrationTest 保留冲突的旧配置，核对重启后的 Cookie、移动推荐凭据、心跳 CSRF、切号后迟到响应及游客零写入。旧测试中历史和推荐单独生效的预期按上述用户要求更新。分支 562 项、含其他改动的集成快照 591 项全部通过。快照额外覆盖番剧、评论与回复在旧历史分配下使用主账号。

B3110 独立测试版刷新后，当前账号缓存更新，18 个缓存标题在首页可见，另一账号和游客缓存均未改变。未代用户切换真实账号或上报播放进度。未在该设备证实此前推荐兴趣偏差由账号分配引起。
