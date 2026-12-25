# 网络接口覆盖矩阵

本项目位置相对 app/src/main/java/ink/tooru/bicobico，参考位置相对 PiliPlus lib。按路径聚合，包含探测和兼容分支。调用点为静态候选，页面只列首个命中。局部修复范围见 NETWORK_REVIEW.md。

方法 | 主机 | 路径 | 本项目 | http/api.dart | 参考调用或同功能候选 | 页面候选 | 审查状态
---|---|---|---|---|---|---|---
GET | api.vc.bilibili.com | /account/v1/user/cards | data/Messages.kt:230 | sessionAccountList:502 | http/msg.dart:508 | — | 同功能候选，协议待核
gRPC | app.bilibili.com | /bilibili.community.service.dm.v1.DM/DmSegMobile | data/MobileDanmaku.kt:12 | — | grpc/dm.dart:9, grpc/url.dart:18 | — | 已定位，待逐链核验
POST | api.vc.bilibili.com | /link_setting/v1/link_setting/set_msg_dnd | data/PrivateChat.kt:10 | setMsgDnd:820 | http/msg.dart:460 | pages/common/common_whisper_controller.dart:51 | 同路径待逐链核验
POST | passport.bilibili.com | /login/exit/v2 | data/Session.kt:966 | logout:630 | http/login.dart:515 | pages/setting/view.dart:216 | 同路径待逐链核验
POST | api.live.bilibili.com | /msg/send | data/Session.kt:27, data/WebRequests.kt:33 | sendLiveMsg:319 | http/live.dart:50 | pages/live_room/send_danmaku/view.dart:184 | 局部修复 · 直播弹幕表单
GET | api.bilibili.com | /ogv/player/playview | data/WebRequests.kt:35 | ogvUrl:28 | models/common/video/video_type.dart:11, models/common/video/video_type.dart:18, utils/accounts/api_type.dart:107 | — | 同路径待逐链核验
GET | api.bilibili.com | /pgc/player/web/playurl/html5 | data/WebRequests.kt:40 | — | http/api.dart:24 | — | 同功能候选，协议待核
GET | api.bilibili.com | /pgc/player/web/v2/playurl | data/WebRequests.kt:39 | pgcUrl:24 | models/common/video/video_type.dart:12, utils/accounts/api_type.dart:105 | — | 同路径待逐链核验
GET | api.bilibili.com | /pgc/season/index/condition | content/DiscoveryUi.kt:73 | pgcIndexCondition:721 | http/pgc.dart:46 | pages/pgc_index/controller.dart:28 | 同路径待逐链核验
GET | api.bilibili.com | /pgc/season/index/result | data/Bili.kt:62, data/Discovery.kt:249 | pgcIndexResult:723 | http/pgc.dart:23, http/pgc.dart:65, utils/accounts/api_type.dart:79 | pages/pgc_index/controller.dart:49 | 同路径待逐链核验
GET | api.bilibili.com | /pgc/season/web/related/recommend | data/Bili.kt:109 | — | — | — | 暂未定位活动实现
GET | api.bilibili.com | /pgc/view/web/season | content/VideoCover.kt:60, data/Bili.kt:84 | pgcInfo:288 | http/search.dart:158, utils/accounts/api_type.dart:31 | pages/video/introduction/pgc/controller.dart:534 | 同路径待逐链核验
GET | api.bilibili.com | /pgc/view/web/season/user/status | content/WatchPage.kt:1031, data/Session.kt:112, data/ViewingProgress.kt:147 | seasonStatus:980 | http/pgc.dart:248 | pages/video/introduction/pgc/controller.dart:482 | 同路径待逐链核验
GET | api.bilibili.com | /pgc/web/timeline | data/Bili.kt:51 | pgcTimeline:755 | http/pgc.dart:99 | pages/pgc/controller.dart:75 | 同路径待逐链核验
GET | api.live.bilibili.com | /room/v1/Room/get_info | data/WebRequests.kt:30 | — | http/live.dart:120 | — | 同功能候选，协议待核
GET | api.vc.bilibili.com | /session_svr/v1/session_svr/get_sessions | data/Messages.kt:223 | sessionList:496 | grpc/im.dart:64 | — | 同功能候选，协议待核
POST | api.vc.bilibili.com | /session_svr/v1/session_svr/remove_session | data/PrivateChat.kt:11 | removeMsg:691 | http/msg.dart:259 | pages/common/common_whisper_controller.dart:16 | 同路径待逐链核验
POST | api.vc.bilibili.com | /session_svr/v1/session_svr/set_top | data/PrivateChat.kt:9 | setTop:697 | http/msg.dart:334 | — | 同路径待逐链核验
GET | api.vc.bilibili.com | /session_svr/v1/session_svr/single_unread | data/Community.kt:97 | msgUnread:465 | http/msg.dart:577 | pages/main/controller.dart:124 | 局部修复 · 授权与计数
POST | api.vc.bilibili.com | /session_svr/v1/session_svr/update_ack | data/PrivateChat.kt:8 | ackSessionMsg:527 | http/msg.dart:360 | pages/whisper/widgets/item.dart:44 | 同路径待逐链核验
GET | api.vc.bilibili.com | /svr_sync/v1/svr_sync/fetch_session_msgs | data/Messages.kt:185 | sessionMsg:516 | grpc/im.dart:45 | — | 同功能候选，协议待核
POST | api.vc.bilibili.com | /web_im/v1/web_im/send_msg | data/PrivateChat.kt:12 | sendMsg:673 | grpc/im.dart:12 | — | 同功能候选，协议待核
POST | api.vc.bilibili.com | /x/bplus/im/report/add | data/PrivateChat.kt:13 | imMsgReport:991 | http/msg.dart:616 | pages/whisper_detail/controller.dart:168 | 同路径待逐链核验
POST | api.bilibili.com | /x/click-interface/web/heartbeat | data/Session.kt:111, data/ViewingProgress.kt:92, data/ViewingProgress.kt:117 | heartBeat:275 | http/video.dart:781, utils/accounts/account_manager/account_mgr.dart:48, utils/accounts/api_type.dart:13 | — | 同路径待逐链核验
POST | api.bilibili.com | /x/dynamic/feed/draw/upload_bfs | data/Session.kt:788 | uploadBfs:707 | http/msg.dart:182 | pages/common/publish/common_rich_text_pub_page.dart:515 | 同路径待逐链核验
GET | api.bilibili.com | /x/emote/user/panel/web | content/Messages.kt:86 | myEmote:198 | http/reply.dart:144 | pages/emote/controller.dart:32 | 同路径待逐链核验
GET | api.bilibili.com | /x/frontend/finger/spi | data/LoginGuest.kt:21, data/WebRequests.kt:18 | — | utils/accounts/account.dart:205 | — | 已定位，待逐链核验
GET | api.bilibili.com | /x/msgfeed/at | data/Messages.kt:192 | msgFeedAt:473 | http/msg.dart:50 | pages/msg_feed_top/at_me/controller.dart:37 | 局部修复 · 未读或分页
GET | api.bilibili.com | /x/msgfeed/like | data/Messages.kt:192 | msgFeedLike:475 | http/msg.dart:72 | pages/msg_feed_top/like_me/controller.dart:65 | 局部修复 · 未读或分页
GET | api.bilibili.com | /x/msgfeed/reply | data/Messages.kt:192 | msgFeedReply:471 | http/msg.dart:28 | pages/msg_feed_top/reply_me/controller.dart:38 | 局部修复 · 未读或分页
GET | api.bilibili.com | /x/msgfeed/unread | data/Community.kt:94 | msgFeedUnread:469 | http/msg.dart:594 | pages/main/controller.dart:142 | 局部修复 · 未读或分页
POST | passport.bilibili.com | /x/passport-login/login/sms | data/MobileAuth.kt:195, data/MobileAuth.kt:234, data/MobileAuth.kt:376, data/MobileAuth.kt:399 | logInByAppSms:567 | http/login.dart:307, utils/accounts/api_type.dart:120 | pages/login/controller.dart:528 | 同路径待逐链核验
POST | passport.bilibili.com | /x/passport-login/oauth2/refresh_token | data/MobileAuth.kt:444 | — | — | — | 暂未定位活动实现
POST | passport.bilibili.com | /x/passport-login/sms/send | data/MobileAuth.kt:196, data/MobileAuth.kt:234, data/MobileAuth.kt:261, data/MobileAuth.kt:358 | appSmsCode:563 | http/login.dart:132, utils/accounts/api_type.dart:118 | pages/login/controller.dart:593 | 同路径待逐链核验
GET | passport.bilibili.com | /x/passport-login/web/key | data/MobileAuth.kt:195, data/MobileAuth.kt:235, data/MobileAuth.kt:429 | getWebKey:616 | http/login.dart:86, utils/accounts/api_type.dart:117 | pages/login/controller.dart:264 | 局部修复 · 传输重试
POST | passport.bilibili.com | /x/passport-tv-login/qrcode/auth_code | data/MobileAuth.kt:270 | getTVCode:623 | http/login.dart:43, utils/accounts/api_type.dart:114 | — | 同路径待逐链核验
POST | passport.bilibili.com | /x/passport-tv-login/qrcode/poll | data/MobileAuth.kt:262, data/MobileAuth.kt:277 | qrcodePoll:627 | http/login.dart:63, utils/accounts/api_type.dart:115 | pages/login/controller.dart:93 | 同路径待逐链核验
GET | api.bilibili.com | /x/player/playurl | data/WebRequests.kt:23, platform/ProbeExtras.kt:71 | — | http/api.dart:20 | — | 同功能候选，协议待核
GET | api.bilibili.com | /x/player/videoshot | content/PlayerGestures.kt:347, content/VideoCover.kt:76, data/WebRequests.kt:37 | videoshot:1003 | http/video.dart:1145, utils/accounts/api_type.dart:109 | — | 同路径待逐链核验
GET | api.bilibili.com | /x/player/wbi/playurl | data/WebRequests.kt:22 | ugcUrl:20 | models/common/video/video_type.dart:6, models/common/video/video_type.dart:7, utils/accounts/api_type.dart:104 | — | 同路径待逐链核验
GET | api.bilibili.com | /x/player/wbi/v2 | data/WebRequests.kt:28 | playInfo:34 | http/video.dart:912 | pages/video/controller.dart:1157 | 同路径待逐链核验
GET | api.bilibili.com | /x/polymer/web-dynamic/v1/detail | data/Library.kt:110 | dynamicDetail:534 | http/dynamics.dart:273, utils/accounts/api_type.dart:38 | pages/dynamics_detail/controller.dart:47 | 同路径待逐链核验
GET | api.bilibili.com | /x/polymer/web-dynamic/v1/feed/all | data/ProfileFeed.kt:15, data/ProfileFeed.kt:29 | followDynamic:228 | http/dynamics.dart:47 | pages/dynamics_tab/controller.dart:49 | 同路径待逐链核验
GET | api.bilibili.com | /x/polymer/web-dynamic/v1/feed/space | data/ProfileFeed.kt:29, data/ProfileFeed.kt:151 | memberDynamic:388 | http/member.dart:460 | pages/member_dynamics/controller.dart:46 | 同路径待逐链核验
GET | api.bilibili.com | /x/relation/blacks | data/Library.kt:201 | blackList:411 | http/black.dart:13 | pages/blacklist/controller.dart:64 | 同路径待逐链核验
GET | api.bilibili.com | /x/relation/fans | data/Library.kt:199 | fans:306 | http/fan.dart:15 | pages/fan/controller.dart:33 | 局部修复 · 粉丝路径与排序
GET | api.bilibili.com | /x/relation/followings | data/Library.kt:200 | followings:298 | http/dynamics.dart:111, http/follow.dart:17 | pages/dynamics/controller.dart:159 | 局部修复 · 关注排序
POST | api.bilibili.com | /x/relation/modify | data/Community.kt:74, data/Session.kt:284 | relationMod:166 | http/video.dart:707 | pages/blacklist/controller.dart:49 | 局部修复 · 关注上下文
POST | passport.bilibili.com | /x/safecenter/captcha/pre | data/MobileAuth.kt:194 | preCapture:589 | http/login.dart:370, utils/accounts/api_type.dart:122 | pages/login/controller.dart:149 | 同路径待逐链核验
GET | api.bilibili.com | /x/space/bangumi/follow/list | data/Discovery.kt:244, data/Library.kt:185 | favPgc:408 | http/fav.dart:388 | pages/fav/pgc/controller.dart:40 | 同路径待逐链核验
GET | api.bilibili.com | /x/space/masterpiece | content/CommunityUi.kt:241 | — | — | — | 暂未定位活动实现
GET | api.bilibili.com | /x/space/top/arc | content/CommunityUi.kt:239 | getTopVideoApi:633 | http/member.dart:664 | — | 同路径待逐链核验
GET | api.bilibili.com | /x/space/wbi/arc/search | data/Community.kt:146, data/ProfileFeed.kt:30 | searchArchive:381 | http/member.dart:377, utils/accounts/api_type.dart:99 | pages/member_video_web/archive/controller.dart:55 | 同路径待逐链核验
GET | message.bilibili.com | /x/sys-msg/query_notify_list | data/Messages.kt:212 | msgSysNotify:477 | http/msg.dart:118 | pages/msg_feed_top/sys_msg/controller.dart:53 | 局部修复 · 系统通知分页
POST | api.bilibili.com | /x/v2/dm/post | data/Session.kt:843 | shootDanmaku:425 | http/danmaku.dart:51 | pages/video/send_danmaku/view.dart:435 | 同路径待逐链核验
GET | api.bilibili.com | /x/v2/dm/web/seg.so | data/WebRequests.kt:161 | — | grpc/dm.dart:9 | — | 同功能候选，协议待核
GET | app.bilibili.com | /x/v2/feed/index | data/MobileAuth.kt:507 | recommendListApp:5 | http/video.dart:170, utils/accounts/api_type.dart:68 | pages/rcmd/controller.dart:32 | 局部修复 · 传输重试
POST | api.bilibili.com | /x/v2/history/toview/add | data/Community.kt:87 | toViewLater:391 | http/user.dart:177 | pages/common/common_intro_controller.dart:159 | 同路径待逐链核验
POST | api.bilibili.com | /x/v2/history/toview/v2/dels | data/Community.kt:86 | toViewDel:394 | http/user.dart:201 | pages/common/common_intro_controller.dart:158 | 同路径待逐链核验
GET | api.bilibili.com | /x/v2/history/toview/web | data/WebRequests.kt:29 | seeYouLater:238 | http/user.dart:67 | pages/later/controller.dart:100 | 同路径待逐链核验
GET | api.bilibili.com | /x/v2/reply | data/Community.kt:56 | replyList:173 | http/reply.dart:31, http/reply.dart:42, utils/accounts/api_type.dart:9 | — | 同路径待逐链核验
POST | api.bilibili.com | /x/v2/reply/action | content/Comments.kt:238 | likeReply:179 | http/reply.dart:123 | pages/video/reply/widgets/zan_grpc.dart:63 | 同路径待逐链核验
POST | api.bilibili.com | /x/v2/reply/add | content/Comments.kt:360 | replyAdd:185 | http/video.dart:648 | pages/dynamics_repost/view.dart:462 | 同路径待逐链核验
GET | api.bilibili.com | /x/v2/reply/main | data/WebRequests.kt:38 | — | http/reply.dart:31 | — | 同功能候选，协议待核
GET | api.bilibili.com | /x/v2/reply/reply | data/Community.kt:56 | replyReplyList:176 | http/reply.dart:68, utils/accounts/api_type.dart:10 | — | 同路径待逐链核验
GET | api.bilibili.com | /x/v3/fav/folder/created/list-all | data/Library.kt:173, data/VideoActions.kt:26 | favFolder:151 | http/fav.dart:717, http/fav.dart:734 | pages/setting/models/extra_settings.dart:413 | 同路径待逐链核验
POST | api.bilibili.com | /x/v3/fav/resource/batch-deal | data/WebRequests.kt:43 | favVideo:112 | http/fav.dart:645 | pages/common/common_intro_controller.dart:239 | 局部修复 · 收藏表单
GET | api.bilibili.com | /x/v3/fav/resource/list | data/Library.kt:180 | favResourceList:101 | http/fav.dart:63 | pages/fav_detail/controller.dart:150 | 同路径待逐链核验
POST | api.bilibili.com | /x/web-interface/archive/like | content/VideoActions.kt:70, data/WebRequests.kt:41 | — | http/video.dart:526 | — | 同功能候选，协议待核
GET | api.bilibili.com | /x/web-interface/archive/related | data/Bili.kt:114 | relatedList:158 | http/video.dart:408, utils/accounts/api_type.dart:72 | pages/video/related/controller.dart:23 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/archive/relation | data/VideoActions.kt:17 | videoRelation:712 | http/video.dart:393 | pages/episode_panel/view.dart:241 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/card | data/Community.kt:28, data/Session.kt:1020 | memberCardInfo:366 | http/member.dart:336 | pages/follow/controller.dart:59 | 同路径待逐链核验
POST | api.bilibili.com | /x/web-interface/coin/add | content/VideoActions.kt:74, data/WebRequests.kt:42 | — | http/video.dart:446 | — | 同功能候选，协议待核
POST | api.bilibili.com | /x/web-interface/feedback/dislike | data/Session.kt:113, data/Session.kt:191 | — | http/video.dart:572 | — | 同功能候选，协议待核
GET | api.bilibili.com | /x/web-interface/history/cursor | data/Library.kt:163, data/Session.kt:111 | historyList:241 | http/user.dart:94 | pages/history/controller.dart:139 | 局部修复 · 历史游标
GET | api.bilibili.com | /x/web-interface/nav | data/WebRequests.kt:19 | userInfo:201 | http/user.dart:39, utils/wbi_sign.dart:78 | pages/mine/controller.dart:132 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/nav/stat | data/Session.kt:1016 | userStatOwner:204 | http/user.dart:50 | pages/mine/controller.dart:160 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/popular | data/Bili.kt:57, platform/NetworkProbe.kt:34 | hotList:16 | http/video.dart:222, utils/accounts/api_type.dart:71 | pages/hot/controller.dart:19 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/search/type | data/WebRequests.kt:26 | — | http/search.dart:80 | — | 同功能候选，协议待核
GET | api.bilibili.com | /x/web-interface/suggest | data/WebRequests.kt:27 | searchSuggest:266 | http/search.dart:27, utils/accounts/api_type.dart:95 | pages/search/controller.dart:215 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/view/detail | data/Bili.kt:116 | — | http/video.dart:379 | — | 同功能候选，协议待核
GET | api.bilibili.com | /x/web-interface/view/detail/tag | data/WebRequests.kt:36 | videoTags:686 | http/user.dart:338 | pages/common/common_intro_controller.dart:152 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/wbi/index/top/feed/rcmd | data/WebRequests.kt:20 | recommendListWeb:7 | http/video.dart:89, utils/accounts/api_type.dart:67 | pages/rcmd/controller.dart:34 | 同路径待逐链核验
GET | api.bilibili.com | /x/web-interface/wbi/search/type | data/WebRequests.kt:25 | searchByType:269 | models/common/search/search_type.dart:33, utils/accounts/api_type.dart:96 | — | 局部修复 · 搜索来源页
GET | api.bilibili.com | /x/web-interface/wbi/view | data/WebRequests.kt:21 | videoIntro:39 | http/video.dart:379, utils/accounts/api_type.dart:8 | pages/video/introduction/ugc/controller.dart:108 | 同路径待逐链核验
GET | api.live.bilibili.com | /xlive/web-interface/v1/index/getList | data/Discovery.kt:11 | — | http/live.dart:225 | — | 同功能候选，协议待核
GET | api.live.bilibili.com | /xlive/web-interface/v1/webMain/getList | data/Bili.kt:47 | — | http/live.dart:225 | — | 同功能候选，协议待核
GET | api.live.bilibili.com | /xlive/web-room/v1/dM/gethistory | data/Bili.kt:221 | liveRoomDmPrefetch:327 | http/live.dart:134, utils/accounts/api_type.dart:43 | pages/live_room/controller_mixin/dm.dart:23 | 同路径待逐链核验
GET | api.live.bilibili.com | /xlive/web-room/v1/index/getDanmuInfo | data/LiveChat.kt:20 | liveRoomDmToken:331 | http/live.dart:162, utils/accounts/api_type.dart:42 | pages/live_room/controller_mixin/dm_stream.dart:41 | 同路径待逐链核验
GET | api.live.bilibili.com | /xlive/web-room/v2/index/getRoomPlayInfo | data/Discovery.kt:10 | liveRoomInfo:316 | http/live.dart:90, utils/accounts/api_type.dart:35 | pages/live_room/controller.dart:143 | 局部修复 · 清晰度与线路
GET | api.live.bilibili.com | /xlive/web-ucenter/user/following | data/Discovery.kt:9 | liveFollow:786 | http/live.dart:252 | pages/live_follow/controller.dart:34 | 局部修复 · 直播关注分页
GET |  | https://dns.alidns.com/resolve | platform/ProbeExtras.kt:32 | — | — | — | 暂未定位活动实现
GET |  | https://static.geetest.com/static/tools/gt.js | platform/VerifyActivity.kt:101 | — | pages/login/geetest/geetest_webview_dialog.dart:30, http/login.dart:354 | — | 同功能候选，协议待核
WS |  | wss://{host}/sub | data/LiveChat.kt:134 | — | pages/live_room/controller_mixin/dm_stream.dart:48 | — | 已定位，待逐链核验
GET |  | {server}/skipSegments | content/PlaybackSettings.kt:297, content/PlaybackSettings.kt:334, data/CommunitySources.kt:32, data/CommunitySources.kt:33, data/CommunitySources.kt:34 | — | http/sponsor_block.dart:78 | — | 已定位，待逐链核验

## 独立传输、WebView 和图像调用点

- content/FocusImage.kt:49
- content/GalleryQr.kt:46
- content/GalleryShare.kt:91
- content/ImageGallery.kt:309
- content/PageTitle.kt:69
- content/PhotoExport.kt:42
- content/PlayerGestures.kt:280
- content/ShareCards.kt:32
- content/VideoCover.kt:108
- data/Bili.kt:32
- data/Bili.kt:204
- data/LiveChat.kt:140
- data/LoginGuest.kt:24
- data/MobileAuth.kt:241
- data/MobileDanmaku.kt:170
- data/Session.kt:317
- data/Session.kt:970
- data/Subtitles.kt:81
- data/Transport.kt:168
- data/VideoMarks.kt:151
- data/WebRequests.kt:232
- platform/NetworkProbe.kt:71
- platform/NetworkProbe.kt:145
- platform/NetworkProbe.kt:148
- platform/ProbeExtras.kt:33
- platform/ProbeExtras.kt:72
- platform/ProbeExtras.kt:86
- platform/SpatialApplication.kt:22
- platform/VerifyActivity.kt:95
- player/CdnTest.kt:76
- player/Playback.kt:62
- player/RangeSource.kt:62
- player/RangeSource.kt:65
