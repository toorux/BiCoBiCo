# PiliPlus 网络核对记录

基线为 kettu/9-piliplus-2 的 eb989e9，参考为本地 PiliPlus 72422c2。初始 git status 无改动。本文行号指本次修改后源码，旧行为可用 git show eb989e9:对应路径复核。本项目路径相对 app/src/main/java/ink/tooru/bicobico，参考路径相对 lib。

## 覆盖与结论

[清单](NETWORK_INVENTORY.md) 按路径聚合 95 项，另列 33 个请求、加载与传输调用点。17 项标注局部修复，53 项同路径、4 项已定位、17 项同功能候选仍需逐链核验，4 项暂未定位活动实现。使用 python tools/network_inventory.py 参考源码根目录 可重新生成。扫描查找 Kotlin 字符串、已知动态拼接、独立传输入口、Dart 常量、调用与页面引用。方法与主机按项目分发代码分类。未做全程序数据流证明，无法保证每个动态 URL、SDK 内部请求与条件分支均已枚举。路径命中不等于参数、账号和恢复行为一致。

本次没有在真实账号或设备上复现线上故障。下表为源码确认的可触发差异，测试为本地固定响应或请求捕获。网络样本另列。没有将模拟错误解释为线上故障。

## 可复核的修改

范围与触发条件 | 本项目证据及原行为 | PiliPlus 证据 | 修复与本地验证
---|---|---|---
普通读取和移动推荐收到 502、503、504 | data/Transport.kt:149,188、MobileAuth.kt:424,519 原先重放网关错误，传输失败等待时间也不同 | http/init.dart:231、http/retry_interceptor.dart:15-73、utils/storage_pref.dart:570-574 | 保留收到的 HTTP 状态，可重试传输错误最多再试两次，等待 500、1000 ms。RecoveryTest、MobileRecommendationsTest 验证次数、签名、取消和 Retry-After。AccountIntegrationTest 验证发码一次、公钥连接尝试三次、验证码提交零次
直播取流或弹幕凭据收到网关错误 | data/WebRequests.kt:232-284 与 Discovery.kt:205 原先转成 IOException，可能触发换参数或重连 | http/retry_interceptor.dart:15-54、pages/live_room/controller.dart:137-187 | 保留 503，连接失败使用公共读取策略。WebRequestsTest 校验两个阶段各仅一条请求
私信未读存在时首页漏计 | content/HomePage.kt:179 → data/Community.kt:93 → Session.kt:307 → Accounts.kt:27 原路径未放行，异常被当作 0，计数也缺四个字段 | http/msg.dart:575-604、pages/main/controller.dart:122-160 | 仅放行指定主机及路径，补齐参数和六项私信计数。AccountIntegrationTest 验证 10+21、Cookie、Origin、越界主机及子路径拒绝
回复、提及、点赞有下一页或仅有最新点赞 | data/Messages.kt:96,191-216 与 content/Messages.kt:40,90,159 原来不生成社交通知下一页，忽略 latest，系统通知不足 20 条直接结束 | http/msg.dart:23-85,113-130、pages/msg_feed_top 下 reply_me/controller.dart:19、at_me/controller.dart:18、like_me/controller.dart:36-65、sys_msg/controller.dart:18 | 按 id 和对应时间请求，点赞读取 latest 和 total，以 total 游标翻页，系统通知继续使用末条游标。CommunityTest 验证字段、尾页、重复游标和仅最新点赞。系统通知已读上报未对齐
历史列表没有外层 cursor 但末条有 history.oid 和 view_at | data/Library.kt:163-170 依赖外层 cursor 并拼接 business | http/user.dart:86-105、pages/history/controller.dart:59-69,139 | 首屏 type=all、max/view_at 为 0，后续依末条生成。AccountIntegrationTest 捕获首尾页
打开粉丝或关注列表、执行关系修改 | data/Library.kt:199、Community.kt:74、Session.kt:284-307 原粉丝为 followers，缺少排序和关系上下文 | http/fan.dart:14、http/follow.dart:17、pages/fan/controller.dart:32、http/video.dart:706-735 | 改用 fans，分别传 attention 和默认排序，修改关系携带统计、来源和浏览器上下文。AccountIntegrationTest 验证两种 GET、POST 请求头和查询参数
修改收藏夹 | content/VideoActions.kt:78 → data/VideoActions.kt:39 → WebRequests.kt:43,437 原为 deal 和 rid/type | http/api.dart:112、http/fav.dart:639-658、pages/common/common_intro_controller.dart:277 | batch-deal 使用 resources=aid:2，保留增删集合。WebRequestsTest 校验完整编码体、CSRF、来源页和单次写入
分类搜索 | data/WebRequests.kt:431 原来源页只有站点根地址 | http/search.dart:80-90 | 带分类及编码关键词，WebRequestsTest 覆盖空格，特殊保留字符与 Dart encodeFull 的一致性待核
切换直播清晰度或默认线路 | data/Discovery.kt:51,136-203 原把 15000 识别为 HDR，丢弃 15000 和 30000，强改为 10000，并按本地编码与格式重排 | models/common/video/live_quality.dart:6-14、pages/live_room/controller.dart:143,195-243、widgets/header_control.dart:439-460 | 恢复 2K、4K 原画及杜比编号，优先保存的匹配项，其余保留服务器顺序。DiscoveryTest、RecoveryTest 验证质量、线路、地址拼接、解码筛选和切换。实际杜比解码待设备确认
直播关注翻页 | data/Discovery.kt:40-49、content/HomePage.kt:366,395,411 原按 30 条判断结束，缺失状态默认开播 | http/live.dart:252、models_new/live/live_follow/data.dart:20-28、pages/live_follow/controller.dart:18-34 | 每页 9 条，读取 live_count，仅展示在线房间。DiscoveryTest 覆盖缺失状态、离线、重复和总数
发送文字直播弹幕 | data/Catalog.kt:181-188、WebRequests.kt:223 原 URL 表单且缺回复和统计字段 | http/live.dart:40-77 | 使用一次性 multipart，保留签名和两个 CSRF 字段。InteractionTest 与 WebRequestsTest 验证字段、媒体类型及正文不进 URL

旧测试改动依据为上述 retry_interceptor、storage_pref、live_quality、live_room/controller、http/live 的行号。旧版移动推荐测试混合断线与 503，现分别验证两次连接失败后恢复和每种 HTTP 错误仅发一次。公钥失败原断言共三次调用，新断言共四次且独立跟踪每次进度。直播测试分别覆盖缺省顺序与显式偏好，发送测试从 URL 表单断言改为逐项读取 multipart。首次 499 项中公钥旧次数断言失败，调整后重跑。最终结果见 [各测试类统计](NETWORK_TESTS.md)。

## 真实只读样本与构建

本机 PowerShell 未携带登录信息，独立请求 9 个公开路径。热门 20 条、关联视频 40 条、预览 1 张、HTML5 地址 1 条、番剧目录 20 条、直播 index 11 个模块，另有番剧时间表和直播 webMain，均 HTTP 200、业务码 0。游客 nav 为 HTTP 200、业务码 -101。未播放返回媒体，未通过应用端签名或账号链路执行这些探测。

使用工作树 dev.ps1 执行 assembleDebug 和 testDebugUnitTest。默认 JDK 25 不兼容，本次进程指定已有 JDK 21，Kotlin 进程内编译并调高代码缓存，未改持久配置。最终 BUILD SUCCESSFUL，1 分 5 秒，43 个任务，504 项单测全部通过。aapt 确认 ink.tooru.bicobico.debug，版本 1.3.2 (23)，APK 为 arm64-v8a，90,997,938 字节。SHA-256 为 35380B0EC342769DDF9485544D766B995D1AC65FEB7C14F0BD3CA1EE467C959A。Debug 后缀适用于此工作树后续 Debug 构建，正式 applicationId 保持不变。指定模拟器不在线，未安装。

## 保留项与未完成项

- 授权和账号。参考 http/init.dart:40、utils/accounts/account_manager/account_mgr.dart:41-134、utils/accounts/api_type.dart、utils/accounts/account.dart:205。按明确要求保留双授权、账号用途、游客隔离和两个登录入口。data/Session.kt:377,435,724,847,917 与 data/MobileAuth.kt:444 的真实扫码、短信、国际区号、验证恢复、续期及重启需参与验收。区号表为 data/Sms.kt:27 本地快照。验证码脚本与参考 pages/login/geetest/geetest_webview_dialog.dart:30 所用资源不同。
- 尚未定位活动实现的四项为影视相关推荐、移动刷新令牌、空间代表作和 AliDNS 自检。未据此删改。登录凭据不向 CDN、外链或其它账号借用。写操作维持单次提交，避免不明确写入被重放。
- Android Media3 解码、DRM 与地址安全检查保留。直播无可解码封装或编码时仍可尝试 AVC。content/WatchPage.kt:359,421 的自动切线与 data/LiveChat.kt:117 的连接退避未证明和参考一致。普通视频、分 P、番剧、音轨、CDN、字幕、弹幕填屏和连续加载、渐变、WSS、gRPC、图像与空间交互需设备验收。
- 独立动态请求包括 player/Playback.kt:62、RangeSource.kt:62、CdnTest.kt:76、data/Subtitles.kt:81、VideoMarks.kt:151、platform/SpatialApplication.kt:22、NetworkProbe.kt:71,145、ProbeExtras.kt:33,72,86、content/PageTitle.kt:69 与 GalleryShare.kt:91。矩阵附调用点，逐主机重定向、缓存、取消、超时与失败恢复尚未全核。
- 参考 http/video.dart:446,526,572 的投币、点赞、推荐反馈使用移动路径，grpc/im.dart:12,45,64 的私信使用 gRPC。本项目仍用 Web 路径。尚未完成移动授权适用范围与写入等价性核验。首页、排行榜入口、筛选、评论、空间、动态、收藏、心跳、稍后再看等其它分支的逐项对照仍以矩阵待核状态为准。当前未证明全量对齐。
- 未执行真实发码、验证码、登录注销、账号变更、消息、互动、写入或邮件。设备不可用，不能据单测及构建判定真实业务通过。
