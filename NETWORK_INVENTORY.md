# 网络接口覆盖矩阵

本项目位置相对 app/src/main/java/ink/tooru/bicobico，参考位置相对 PiliPlus lib。按路径聚合，包含探测和兼容分支。调用点为静态候选，页面只列首个命中。局部修复范围见 NETWORK_REVIEW.md。

方法 | 主机 | 路径 | 本项目 | http/api.dart | 参考调用或同功能候选 | 页面候选 | 审查状态 | 默认版本字段复查
---|---|---|---|---|---|---|---|---
GET | api.vc.bilibili.com | /account/v1/user/cards | data/Messages.kt:253 | sessionAccountList:502 | http/msg.dart:508 | — | 私信补全仍按 uids 请求 cards，参考 imUserInfos，取人失败保留会话 | 未发现直接使用 APK 构建号，其他差异见审查状态
gRPC | app.bilibili.com | /bilibili.app.im.v1.im/SessionMain | data/MobileIm.kt:11 | — | grpc/im.dart:64, grpc/url.dart:36, pages/whisper/controller.dart:86-106 | — | 主账号移动授权，offsets 按类型保留 normal 与 top，仅展示私信。模拟测试 | 默认 HD 2001100，两个 protobuf 版本字段和 UA 已核对，真实设备保留
gRPC | app.bilibili.com | /bilibili.community.service.dm.v1.DM/DmSegMobile | data/MobileDanmaku.kt:12 | — | grpc/dm.dart:9, grpc/url.dart:18 | — | oid、type、segmentIndex 同源，默认随视频账号，已保存的关闭偏好保留。成功包附带等待只限制下次请求 | 默认 HD 2001100，两个 protobuf 版本字段和 UA 已核对，真实设备保留
gRPC | app.bilibili.com | /bilibili.im.interface.v1.ImInterface/SendMsg | data/MobileIm.kt:13 | — | grpc/im.dart:12, grpc/url.dart:34, pages/whisper_detail/controller.dart:116 | — | 主账号，文字、图片及撤回，新 UUID、单次写入。模拟测试，未实发 | 默认 HD 2001100，两个 protobuf 版本字段和 UA 已核对，真实设备保留
gRPC | app.bilibili.com | /bilibili.im.interface.v1.ImInterface/SyncFetchSessionMsgs | data/MobileIm.kt:12 | — | grpc/im.dart:45, grpc/url.dart:48, pages/whisper_detail/controller.dart:46-58,161 | — | 主账号，20 条，endSeqno 与 beginSeqno，保留末条游标后过滤撤回控制消息。模拟测试 | 默认 HD 2001100，两个 protobuf 版本字段和 UA 已核对，真实设备保留
POST | api.vc.bilibili.com | /link_setting/v1/link_setting/set_msg_dnd | data/PrivateChat.kt:10 | setMsgDnd:820 | http/msg.dart:460 | pages/common/common_whisper_controller.dart:51 | 局部修复 · 免打扰表单 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | passport.bilibili.com | /login/exit/v2 | data/Session.kt:1019 | logout:630 | http/login.dart:515 | pages/setting/view.dart:216 | 按账号提交 biliCSRF，成功才移除本地双授权，另有仅本机退出。真实退出未执行 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.live.bilibili.com | /msg/send | data/Session.kt:27, data/WebRequests.kt:33 | sendLiveMsg:319 | http/live.dart:50 | pages/live_room/send_danmaku/view.dart:184 | 局部修复 · 直播弹幕表单 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /ogv/player/playview | data/WebRequests.kt:35 | ogvUrl:28 | models/common/video/video_type.dart:11, models/common/video/video_type.dart:18, utils/accounts/api_type.dart:107 | — | 局部修复 · 取流上下文 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/player/web/playurl/html5 | data/WebRequests.kt:40 | — | http/api.dart:24 | — | 兼容媒体路径，参考为 PGC 播放接口，未证明等价 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/player/web/v2/playurl | data/WebRequests.kt:39 | pgcUrl:24 | models/common/video/video_type.dart:12, utils/accounts/api_type.dart:105 | — | 局部修复 · 旧接口签名 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/season/index/condition | content/DiscoveryUi.kt:73 | pgcIndexCondition:721 | http/pgc.dart:46 | pages/pgc_index/controller.dart:28 | 影视 index_type 与 type 传入筛选项解析，模拟器返回筛选菜单 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/season/index/result | data/Bili.kt:62, data/Discovery.kt:270 | pgcIndexResult:723 | http/pgc.dart:23, http/pgc.dart:65, utils/accounts/api_type.dart:79 | pages/pgc_index/controller.dart:49 | 局部修复 · 推荐用途 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/season/web/related/recommend | data/Bili.kt:103 | — | — | — | 暂未定位活动实现 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/view/web/season | content/VideoCover.kt:60, data/Bili.kt:78 | pgcInfo:288 | http/search.dart:158, utils/accounts/api_type.dart:31 | pages/video/introduction/pgc/controller.dart:534 | 按 season_id 或 ep_id 读取 result 及剧集，授权归属有差异 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/view/web/season/user/status | content/WatchPage.kt:1227, data/SeasonResume.kt:26, data/ViewingProgress.kt:172 | seasonStatus:980 | http/pgc.dart:248 | pages/video/introduction/pgc/controller.dart:482 | season_id 读取 result.progress，使用当前账号 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /pgc/web/follow/add | content/WatchPage.kt:1070 | pgcAdd:400 | http/video.dart:816 | pages/video/introduction/pgc/controller.dart:337 | 主账号 season_id、csrf 表单，成功更新本地追番状态，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /pgc/web/follow/del | content/WatchPage.kt:1070 | pgcDel:403 | http/video.dart:830 | pages/fav/pgc/controller.dart:55 | 主账号 season_id、csrf 表单，成功取消本地追番状态，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /pgc/web/timeline | data/Bili.kt:51 | pgcTimeline:755 | http/pgc.dart:99 | pages/pgc/controller.dart:75 | 本项目组合番剧及国创七天，参考 types 可选，模拟器有七日栏 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.vc.bilibili.com | /session_svr/v1/session_svr/get_sessions | data/Messages.kt:246 | sessionList:496 | grpc/im.dart:64 | — | 无移动租约的兼容分支，Web end_ts 分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | api.vc.bilibili.com | /session_svr/v1/session_svr/remove_session | data/PrivateChat.kt:11 | removeMsg:691 | http/msg.dart:259 | pages/common/common_whisper_controller.dart:16 | talker_id、session_type 和双 CSRF 签名表单，未实发 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | api.vc.bilibili.com | /session_svr/v1/session_svr/set_top | data/PrivateChat.kt:9 | setTop:697 | http/msg.dart:334 | — | op_type 区分置顶与取消，签名表单，未实发 | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | api.vc.bilibili.com | /session_svr/v1/session_svr/single_unread | data/Community.kt:106 | msgUnread:465 | http/msg.dart:577 | pages/main/controller.dart:124 | 局部修复 · 授权与计数 | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | api.vc.bilibili.com | /session_svr/v1/session_svr/update_ack | data/PrivateChat.kt:8 | ackSessionMsg:527 | http/msg.dart:360 | pages/whisper/widgets/item.dart:44 | 局部修复 · 已读签名 GET | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | api.vc.bilibili.com | /svr_sync/v1/svr_sync/fetch_session_msgs | data/Messages.kt:191 | sessionMsg:516 | grpc/im.dart:45 | — | 无移动租约的兼容分支，Web 序号翻页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | api.vc.bilibili.com | /web_im/v1/web_im/send_msg | data/PrivateChat.kt:12 | sendMsg:673 | grpc/im.dart:12 | — | 无移动租约的兼容分支，签名 Web 表单，未实发 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | api.vc.bilibili.com | /x/bplus/im/report/add | data/PrivateChat.kt:13 | imMsgReport:991 | http/msg.dart:616 | pages/whisper_detail/controller.dart:168 | 局部修复 · 举报表单 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | api.bilibili.com | /x/click-interface/web/heartbeat | data/ViewingProgress.kt:98 | heartBeat:275 | http/video.dart:781, utils/accounts/account_manager/account_mgr.dart:48, utils/accounts/api_type.dart:13 | — | 历史用途，按 cid、played_time 及影视字段写入，合并进度，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/dynamic/feed/draw/upload_bfs | data/Session.kt:807 | uploadBfs:707 | http/msg.dart:182 | pages/common/publish/common_rich_text_pub_page.dart:515 | multipart 的 file_up、biz、csrf，上传回包先核对账号版本 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/emote/user/panel/web | content/Messages.kt:86 | myEmote:198 | http/reply.dart:144 | pages/emote/controller.dart:32 | 局部修复 · 表情上下文 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | app.bilibili.com | /x/feed/dislike | data/MobileAuth.kt:493 | feedDislike:11 | http/video.dart:572, utils/accounts/api_type.dart:69 | — | 局部修复 · 移动推荐反馈 | 移动反馈 build=1，http/video.dart:578
GET | api.bilibili.com | /x/frontend/finger/spi | data/LoginGuest.kt:21, data/WebRequests.kt:18 | — | utils/accounts/account.dart:205 | — | 无登录凭据取 b_3、b_4，本地补 b_nut。登录游客独立轮换 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/msgfeed/at | data/Messages.kt:199 | msgFeedAt:473 | http/msg.dart:50 | pages/msg_feed_top/at_me/controller.dart:37 | 局部修复 · 未读或分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | api.bilibili.com | /x/msgfeed/like | data/Messages.kt:199 | msgFeedLike:475 | http/msg.dart:72 | pages/msg_feed_top/like_me/controller.dart:65 | 局部修复 · 未读或分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | api.bilibili.com | /x/msgfeed/reply | data/Messages.kt:199 | msgFeedReply:471 | http/msg.dart:28 | pages/msg_feed_top/reply_me/controller.dart:38 | 局部修复 · 未读或分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | api.bilibili.com | /x/msgfeed/unread | data/Community.kt:103 | msgFeedUnread:469 | http/msg.dart:594 | pages/main/controller.dart:142 | 局部修复 · 未读或分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | passport.bilibili.com | /x/passport-login/login/sms | data/MobileAuth.kt:195, data/MobileAuth.kt:217, data/MobileAuth.kt:236, data/MobileAuth.kt:262, data/MobileAuth.kt:380, data/MobileAuth.kt:403 | logInByAppSms:567 | http/login.dart:307, utils/accounts/api_type.dart:120 | pages/login/controller.dart:528 | 验证码按非空数字提交，公钥和提交共用登录等待，保留同 UID 双授权，待真人 | HD 2001100，统计 2.0.1，待本人短信复测
POST | passport.bilibili.com | /x/passport-login/oauth2/refresh_token | data/MobileAuth.kt:460 | — | — | — | 暂未定位活动实现 | 未定位上游同路径，保留客户端归属
POST | passport.bilibili.com | /x/passport-login/sms/send | data/MobileAuth.kt:196, data/MobileAuth.kt:217, data/MobileAuth.kt:236, data/MobileAuth.kt:265, data/MobileAuth.kt:362 | appSmsCode:563 | http/login.dart:132, utils/accounts/api_type.dart:118 | pages/login/controller.dart:593 | 保留本地号码全部数字。发码独立计时，挑战见 ACCOUNT_AUTH.md，待真人 | HD 2001100，统计 2.0.1，待本人短信复测
GET | passport.bilibili.com | /x/passport-login/web/key | data/MobileAuth.kt:195, data/MobileAuth.kt:237, data/MobileAuth.kt:445 | getWebKey:616 | http/login.dart:86, utils/accounts/api_type.dart:117 | pages/login/controller.dart:264 | 局部修复 · 传输重试 | 默认公共请求头，不传 APK build
POST | passport.bilibili.com | /x/passport-tv-login/qrcode/auth_code | data/MobileAuth.kt:274 | getTVCode:623 | http/login.dart:43, utils/accounts/api_type.dart:114 | — | 签名查询与空 POST，local_id 可由已有配置指定，独立验收包已实际取码 | 默认公共请求头，不传 APK build
POST | passport.bilibili.com | /x/passport-tv-login/qrcode/poll | data/MobileAuth.kt:266, data/MobileAuth.kt:281 | qrcodePoll:627 | http/login.dart:63, utils/accounts/api_type.dart:115 | pages/login/controller.dart:93 | 实际扫码成功，保存前核对双授权，服务端过期码和本地超时另有单测 | 默认公共请求头，不传 APK build
GET | api.bilibili.com | /x/player/playurl | data/WebRequests.kt:23, platform/ProbeExtras.kt:71 | — | http/api.dart:20 | — | HTML5 兼容及诊断，参考主路径为 WBI，不能等同主路径 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/player/videoshot | content/PlayerGestures.kt:396, content/VideoCover.kt:76, data/WebRequests.kt:37 | videoshot:1003 | http/video.dart:1145, utils/accounts/api_type.dart:109 | — | bvid、cid、index=1，视频用途，预览仅取所需雪碧图 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/player/wbi/playurl | data/WebRequests.kt:22 | ugcUrl:20 | models/common/video/video_type.dart:6, models/common/video/video_type.dart:7, utils/accounts/api_type.dart:104 | — | 局部修复 · 取流上下文 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/player/wbi/v2 | data/WebRequests.kt:28 | playInfo:34 | http/video.dart:912 | pages/video/controller.dart:1157 | 签名参数覆盖 aid、bvid、cid、season_id、ep_id，历史用途，解析字幕与进度 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/polymer/web-dynamic/v1/detail | data/Library.kt:110 | dynamicDetail:534 | http/dynamics.dart:273, utils/accounts/api_type.dart:38 | pages/dynamics_detail/controller.dart:47 | 局部修复 · 动态详情 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/polymer/web-dynamic/v1/feed/all | data/ProfileFeed.kt:15, data/ProfileFeed.kt:29 | followDynamic:228 | http/dynamics.dart:47 | pages/dynamics_tab/controller.dart:49 | 按 host_mid 或 type 及 offset 请求，拒绝不自动重发，保留服务器等待，空页续读与缓存另核 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/polymer/web-dynamic/v1/feed/space | data/ProfileFeed.kt:29, data/ProfileFeed.kt:151 | memberDynamic:388 | http/member.dart:460 | pages/member_dynamics/controller.dart:46 | 空间 WBI、来源页与设备上下文，空页回退和本地冷却不同 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/relation/blacks | data/Library.kt:216 | blackList:411 | http/black.dart:13 | pages/blacklist/controller.dart:64 | 局部修复 · 黑名单参数 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/relation/fans | data/Library.kt:214 | fans:306 | http/fan.dart:15 | pages/fan/controller.dart:33 | 局部修复 · 粉丝路径与排序 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/relation/followings | data/Library.kt:215 | followings:298 | http/dynamics.dart:111, http/follow.dart:17 | pages/dynamics/controller.dart:159 | 局部修复 · 关注排序 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/relation/modify | data/Community.kt:83, data/Session.kt:290 | relationMod:166 | http/video.dart:707 | pages/blacklist/controller.dart:49 | 局部修复 · 关注上下文 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | passport.bilibili.com | /x/safecenter/captcha/pre | data/MobileAuth.kt:194 | preCapture:589 | http/login.dart:370, utils/accounts/api_type.dart:122 | pages/login/controller.dart:149 | 空表单取挑战，WebView 由本人完成，未代验 | 默认公共请求头，不传 APK build
GET | api.bilibili.com | /x/space/bangumi/follow/list | data/Discovery.kt:265, data/Library.kt:200 | favPgc:408 | http/fav.dart:388 | pages/fav/pgc/controller.dart:40 | type 分番剧影视，参考按 pn，本地另带 ps=20 或 24，短页终止待实测 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/space/masterpiece | content/CommunityUi.kt:241 | — | — | — | 暂未定位活动实现 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/space/top/arc | content/CommunityUi.kt:239 | getTopVideoApi:633 | http/member.dart:664 | — | 携带 vmid 展示指定用户置顶，参考调用未传 vmid，响应形态需核验 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/space/wbi/arc/search | data/Community.kt:156, data/ProfileFeed.kt:30 | searchArchive:381 | http/member.dart:377, utils/accounts/api_type.dart:99 | pages/member_video_web/archive/controller.dart:55 | 局部修复 · 推荐用途与签名 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | message.bilibili.com | /x/sys-msg/query_notify_list | data/Messages.kt:220 | msgSysNotify:477 | http/msg.dart:118 | pages/msg_feed_top/sys_msg/controller.dart:53 | 局部修复 · 系统通知分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
GET | message.bilibili.com | /x/sys-msg/update_cursor | data/Messages.kt:229 | msgSysUpdateCursor:482 | http/msg.dart:141 | pages/msg_feed_top/sys_msg/controller.dart:27 | 局部修复 · 系统通知分页 | Web 消息链路，build=0 或省略，参照 http/msg.dart
POST | api.bilibili.com | /x/v2/dm/post | data/Session.kt:893 | shootDanmaku:425 | http/danmaku.dart:51 | pages/video/send_danmaku/view.dart:435 | 普通弹幕表单按分 P 发送，微秒时间戳，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v2/dm/web/seg.so | data/WebRequests.kt:163 | — | grpc/dm.dart:9 | — | 本地 Web 分段备用，参考活动实现是 gRPC。模拟器弹幕列表可越过进度 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | app.bilibili.com | /x/v2/feed/index | data/MobileAuth.kt:218, data/MobileAuth.kt:546 | recommendListApp:5 | http/video.dart:170, utils/accounts/api_type.dart:68 | pages/rcmd/controller.dart:32 | 局部修复 · 已授权推荐账号默认使用移动请求，保留既有偏好和传输重试 | 默认 android_i 8430300，统计 8.43.0，HD UA
POST | api.bilibili.com | /x/v2/history/delete | data/HistoryDelete.kt:13, data/ViewingProgress.kt:133 | delHistory:253 | http/user.dart:257 | pages/history/controller.dart:112 | business 与顶层 kid 组成删除标识，jsonp、csrf 和当前账号请求头，单次写入，拦截测试 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/v2/history/toview/add | data/Community.kt:96 | toViewLater:391 | http/user.dart:177 | pages/common/common_intro_controller.dart:159 | aid 与 csrf 的表单，单次写入，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/v2/history/toview/v2/dels | data/Community.kt:95 | toViewDel:394 | http/user.dart:201 | pages/common/common_intro_controller.dart:158 | resources 与 csrf 的表单，单次写入，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v2/history/toview/web | data/WebRequests.kt:29 | seeYouLater:238 | http/user.dart:67 | pages/later/controller.dart:100 | WBI 含 viewed、asc、need_split、web_location，页大小 20 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v2/reply | data/Community.kt:61 | replyList:173 | http/reply.dart:31, http/reply.dart:42, utils/accounts/api_type.dart:9 | — | 登录主评论按 sort、pn、ps 请求，本项目主账号负责互动 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/v2/reply/action | content/Comments.kt:238 | likeReply:179 | http/reply.dart:123 | pages/video/reply/widgets/zan_grpc.dart:63 | type、oid、rpid、action、csrf 表单，未实发 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/v2/reply/add | content/Comments.kt:360 | replyAdd:185 | http/video.dart:648 | pages/dynamics_repost/view.dart:462 | 局部修复 · 评论字段 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v2/reply/main | data/WebRequests.kt:38 | — | http/reply.dart:31 | — | 游客无 Cookie，mode 与 pagination_str 对应参考动态拼接路径，模拟器显示评论 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v2/reply/reply | data/Community.kt:57 | replyReplyList:176 | http/reply.dart:68, utils/accounts/api_type.dart:10 | — | 局部修复 · 楼中楼上下文 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | app.bilibili.com | /x/v2/view/coin/add | data/MobileAuth.kt:491 | coinVideo:82 | http/video.dart:446 | pages/common/common_intro_controller.dart:132 | 局部修复 · 移动投币 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | app.bilibili.com | /x/v2/view/like | data/MobileAuth.kt:485 | likeVideo:53 | http/video.dart:526 | pages/video/introduction/pgc/controller.dart:138 | 局部修复 · 移动点赞与取消 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v3/fav/folder/created/list-all | data/Library.kt:188, data/VideoActions.kt:27 | favFolder:151 | http/fav.dart:717, http/fav.dart:734 | pages/setting/models/extra_settings.dart:413 | up_mid 取全部文件夹，视频场景增加 rid 和 type，解析 fav_state | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/v3/fav/resource/batch-deal | data/WebRequests.kt:43 | favVideo:112 | http/fav.dart:645 | pages/common/common_intro_controller.dart:239 | 局部修复 · 收藏表单 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/v3/fav/resource/list | data/Library.kt:195 | favResourceList:101 | http/fav.dart:63 | pages/fav_detail/controller.dart:150 | 局部修复 · 收藏排序 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/web-interface/archive/like | content/VideoActions.kt:70, data/WebRequests.kt:41 | — | http/video.dart:526 | — | 局部修复 · 旧会话 Web 点赞 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/archive/related | data/Bili.kt:108 | relatedList:158 | http/video.dart:408, utils/accounts/api_type.dart:72 | pages/video/related/controller.dart:23 | 局部修复 · 推荐用途 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/archive/relation | data/VideoActions.kt:17 | videoRelation:712 | http/video.dart:393 | pages/episode_panel/view.dart:241 | 局部修复 · 互动状态查询 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/card | data/Community.kt:28, data/Session.kt:1113 | memberCardInfo:366 | http/member.dart:336 | pages/follow/controller.dart:59 | 局部修复 · 个人资料参数，空间保留横幅 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/web-interface/coin/add | content/VideoActions.kt:74, data/WebRequests.kt:42 | — | http/video.dart:446 | — | 局部修复 · 旧会话 Web 投币 | 未发现直接使用 APK 构建号，其他差异见审查状态
POST | api.bilibili.com | /x/web-interface/feedback/dislike | data/MobileAuth.kt:493, data/MobileAuth.kt:498, data/Session.kt:118, data/Session.kt:196, data/Session.kt:863 | — | http/video.dart:572 | — | 局部修复 · Web 推荐反馈 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/history/cursor | data/Library.kt:186 | historyList:241 | http/user.dart:94 | pages/history/controller.dart:139 | 局部修复 · 历史游标 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/nav | data/WebRequests.kt:19 | userInfo:201 | http/user.dart:39, utils/wbi_sign.dart:78 | pages/mine/controller.dart:132 | 检查登录与 WBI 图片，游客 -101 不据此退出已登录的其它账号 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/nav/stat | data/Session.kt:1109 | userStatOwner:204 | http/user.dart:50 | pages/mine/controller.dart:160 | 登录后补充统计，迟到结果检查会话，待真人 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/popular | data/Bili.kt:57, platform/NetworkProbe.kt:34 | hotList:16 | http/video.dart:222, utils/accounts/api_type.dart:71 | pages/hot/controller.dart:19 | 局部修复 · 推荐用途 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/search/type | data/WebRequests.kt:26 | — | http/search.dart:80 | — | 本地未签名兼容分支，参考默认签名搜索，未证明等价 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/suggest | data/WebRequests.kt:27 | searchSuggest:266 | http/search.dart:27, utils/accounts/api_type.dart:95 | pages/search/controller.dart:215 | WBI 的 term、highlight、spmid、web_location，取 result.tag | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/view/detail | data/Bili.kt:110 | — | http/video.dart:379 | — | 本地相关推荐为空时补查，参考主详情走 WBI，待核 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/view/detail/tag | data/WebRequests.kt:36 | videoTags:686 | http/user.dart:338 | pages/common/common_intro_controller.dart:152 | bvid 和可选 cid，解析数组，播放器显示标签 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/wbi/index/top/feed/rcmd | data/WebRequests.kt:20 | recommendListWeb:7 | http/video.dart:89, utils/accounts/api_type.dart:67 | pages/rcmd/controller.dart:34 | 局部修复 · V8 刷新类型 | 首页 V8，version=1 为接口参数，http/video.dart:78–89
GET | api.bilibili.com | /x/web-interface/wbi/search/type | data/WebRequests.kt:25 | searchByType:269 | models/common/search/search_type.dart:33, utils/accounts/api_type.dart:96 | — | 局部修复 · 搜索来源页 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.bilibili.com | /x/web-interface/wbi/view | data/WebRequests.kt:21 | videoIntro:39 | http/video.dart:379, utils/accounts/api_type.dart:8 | pages/video/introduction/ugc/controller.dart:108 | 按 bvid 或 aid 取详情及分 P，本项目主账号与参考 heartbeat 分配不同 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-interface/v1/index/getList | data/Discovery.kt:11 | — | http/live.dart:225 | — | 局部修复 · 保留 HTTP 状态 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-interface/v1/webMain/getList | data/Bili.kt:47 | — | http/live.dart:225 | — | 本地备用公开列表，参考移动推荐以 feed 返回，未等价 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-room/v1/dM/gethistory | data/Bili.kt:215 | liveRoomDmPrefetch:327 | http/live.dart:134, utils/accounts/api_type.dart:43 | pages/live_room/controller_mixin/dm.dart:23 | roomid 和直播来源页，历史仅作补充，当前走公开客户端 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-room/v1/index/getDanmuInfo | data/LiveChat.kt:25 | liveRoomDmToken:331 | http/live.dart:162, utils/accounts/api_type.dart:42 | pages/live_room/controller_mixin/dm_stream.dart:41 | WBI id、web_location，凭据与房间按主账号绑定 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-room/v1/index/getH5InfoByRoom | data/WebRequests.kt:30 | liveRoomInfoH5:322 | http/live.dart:120, utils/accounts/api_type.dart:36 | pages/live_room/controller.dart:247 | H5 房间与主播、观看文案，和取流分别加载，状态由取流检查 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-room/v2/index/getRoomPlayInfo | data/Discovery.kt:10 | liveRoomInfo:316 | http/live.dart:90, utils/accounts/api_type.dart:35 | pages/live_room/controller.dart:143 | 局部修复 · 清晰度与线路 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.live.bilibili.com | /xlive/web-ucenter/user/following | data/Discovery.kt:9 | liveFollow:786 | http/live.dart:252 | pages/live_follow/controller.dart:34 | 局部修复 · 直播关注分页 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | api.geetest.com | https://api.geetest.com/gettype.php | platform/VerifyActivity.kt:114 | — | pages/login/geetest/geetest_webview_dialog.dart:31–53 | — | gt 与时间戳 JSONP 回调，双资源就绪后启动，待真人复验 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | dns.alidns.com | https://dns.alidns.com/resolve | platform/ProbeExtras.kt:32 | — | — | — | 暂未定位活动实现 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | static.geetest.com | https://static.geetest.com/static/js/fullpage.0.0.0.js | platform/VerifyActivity.kt:113 | — | pages/login/geetest/geetest_webview_dialog.dart:30–53 | — | bind 弹窗，主框架消息端口接收结果，待真人复验 | 未发现直接使用 APK 构建号，其他差异见审查状态
WS | {host} | wss://{host}/sub | data/LiveChat.kt:159 | — | pages/live_room/controller_mixin/dm_stream.dart:48 | — | tcp/live.dart:174,183-193,244-264,290-301，v3 Brotli 兼容 zlib，顺序建连、30 秒心跳。模拟器已收实时消息 | 未发现直接使用 APK 构建号，其他差异见审查状态
GET | {server} | {server}/skipSegments | content/PlaybackSettings.kt:297, content/PlaybackSettings.kt:334, data/CommunitySources.kt:32, data/CommunitySources.kt:33, data/CommunitySources.kt:34 | — | http/sponsor_block.dart:78 | — | 使用摘要前缀与本地匹配，参考发送 videoID、cid，保留隐私保护 | 未发现直接使用 APK 构建号，其他差异见审查状态

## 独立传输、WebView 和图像调用点

- content/FocusImage.kt:49
- content/GalleryQr.kt:46
- content/GalleryShare.kt:91
- content/ImageGallery.kt:309
- content/PageTitle.kt:69
- content/PhotoExport.kt:42
- content/PlayerGestures.kt:312
- content/ShareCards.kt:32
- content/VideoCover.kt:108
- data/Bili.kt:32
- data/Bili.kt:198
- data/LiveChat.kt:164
- data/LoginGuest.kt:24
- data/MobileAuth.kt:243
- data/MobileDanmaku.kt:182
- data/MobileIm.kt:295
- data/Session.kt:323
- data/Session.kt:1023
- data/Subtitles.kt:81
- data/Transport.kt:168
- data/VideoMarks.kt:151
- data/VideoMarks.kt:153
- data/WebRequests.kt:234
- platform/NetworkProbe.kt:71
- platform/NetworkProbe.kt:145
- platform/NetworkProbe.kt:148
- platform/ProbeExtras.kt:33
- platform/ProbeExtras.kt:72
- platform/ProbeExtras.kt:86
- platform/SpatialApplication.kt:22
- platform/VerifyActivity.kt:188
- player/CdnTest.kt:76
- player/CdnTest.kt:79
- player/Playback.kt:62
- player/RangeSource.kt:62
- player/RangeSource.kt:65
