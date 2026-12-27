"""Run from repository root with the PiliPlus checkout as argv[1]."""
import re
import sys
from pathlib import Path
from collections import defaultdict

lib = Path(sys.argv[1]) / "lib"
api = (lib / "http/api.dart").read_text(encoding="utf8")
refs = defaultdict(list)
uses = defaultdict(list)
for m in re.finditer(r"(?m)^ +static const (?:String )?(\w+)\s*=\s*'([^']+)'", api):
    path = re.sub(r"^(\$\{[^}]+\}|https?://[^/]+)", "", m[2])
    refs[path].append((m[1],api.count("\n",0,m.start())+1))
for f in sorted(lib.rglob("*.dart")):
    if f.name == "api.dart": continue
    for i,line in enumerate(f.read_text(encoding="utf8").splitlines(),1):
        if line.strip().startswith("//"): continue
        for key in re.findall(r"\bApi\.(\w+)",line):
            uses[key].append(f"{f.relative_to(lib).as_posix()}:{i}")
routes = defaultdict(list)
edges = []
for f in sorted(Path("app/src/main").rglob("*.kt")):
    for i,line in enumerate(f.read_text(encoding="utf8").splitlines(),1):
        if line.strip().startswith("//"): continue
        loc = f"{f.relative_to('app/src/main/java/ink/tooru/bicobico').as_posix()}:{i}"
        if re.search(r"newCall\(|\.enqueue\(|newWebSocket\(|\.execute\(|ImageLoader\.Builder|HttpDataSource\.Factory\(|\.loadDataWithBaseURL|\.loadUrl\(|\.openConnection\(|AsyncImage\(|rememberAsyncImagePainter\(",line):
            edges.append(loc)
        paths = re.findall(r'(?:"|\$API|\$LIVE|https?://[\w.$-]+)(/?(?:x|xlive|room|msg|pgc|ogv|login|session_svr|link_setting|web_im|account|svr_sync|bilibili\.(?:community|app|im)[\w.]+)/[\w./-]+)',line)
        for base,name in [("qr","/x/passport-tv-login/qrcode/"),("passport","/x/passport-login/")]:
            paths.extend(name+x for x in re.findall(base+r'\+"([\w/]+)"',line))
        if '"reply?sort=' in line: paths.extend(["/x/v2/reply","/x/v2/reply/reply"])
        if 'append("/x/msgfeed/")' in line: paths.extend("/x/msgfeed/"+x for x in ("reply","at","like"))
        if '/pgc/web/follow/$verb' in line: paths.extend("/pgc/web/follow/"+verb for verb in ("add","del"))
        if 'wss://' in line: paths.append("wss://{host}/sub")
        if '/skipSegments' in line: paths.append("{server}/skipSegments")
        for external in ("https://static.geetest.com/static/js/fullpage.0.0.0.js","https://api.geetest.com/gettype.php","https://dns.alidns.com/resolve"):
            if external in line: paths.append(external)
        for path in paths:
            if path in ("login/sms","/login/sms") or path.endswith("/") or f.name=="Accounts.kt": continue
            key = path if "{" in path or "://" in path else "/"+path.lstrip("/")
            if loc not in routes[key]: routes[key].append(loc)
# Hosts for relative paths are selected by WebRequests, Session and MobileAuth.
def host(path):
    if "://" in path: return path.split("://",1)[1].split("/",1)[0]
    if path.startswith("{server}"): return "{server}"
    if path.startswith(("/x/passport-","/login/","/x/safecenter/")): return "passport.bilibili.com"
    if path.startswith(("/xlive/","/room/","/msg/")): return "api.live.bilibili.com"
    if path.startswith(("/account/","/session_svr/","/link_setting/","/svr_sync/","/web_im/","/x/bplus/")): return "api.vc.bilibili.com"
    if path.startswith("/x/sys-msg/"): return "message.bilibili.com"
    if path.startswith(("/bilibili.","/x/v2/feed/","/x/v2/view/","/x/feed/")): return "app.bilibili.com"
    return "api.bilibili.com"

# Include controller call sites as candidates, without treating a string match as verification.
methods = {}
callers = defaultdict(list)
for f in sorted((lib/"http").glob("*.dart")):
    owner = method = ""
    for i,line in enumerate(f.read_text("utf8").splitlines(),1):
        if cl := re.search(r"\bclass (\w+)",line):
            owner = cl[1]
        if line.strip().startswith("static ") and (fn := re.search(r" (\w+)(?:<[^()]*>)?\(",line)):
            method = fn[1]
        if owner and method and "Api." in line:
            methods[f"http/{f.name}:{i}"] = owner+"."+method
for f in sorted((lib/"pages").rglob("*.dart")):
    for i,line in enumerate(f.read_text("utf8").splitlines(),1):
        if line.strip().startswith("//"): continue
        for name in re.findall(r"\b\w+Http\.\w+",line):
            callers[name].append(f"{f.relative_to(lib).as_posix()}:{i}")

other = {
    "/x/frontend/finger/spi":"utils/accounts/account.dart:205",
    "https://static.geetest.com/static/js/fullpage.0.0.0.js":"pages/login/geetest/geetest_webview_dialog.dart:30–53",
    "https://api.geetest.com/gettype.php":"pages/login/geetest/geetest_webview_dialog.dart:31–53",
    "/x/web-interface/archive/like":"http/video.dart:526",
    "/x/web-interface/coin/add":"http/video.dart:446",
    "/x/web-interface/feedback/dislike":"http/video.dart:572",
    "/x/v2/reply/main":"http/reply.dart:31",
    "/bilibili.app.im.v1.im/SessionMain":"grpc/im.dart:64, grpc/url.dart:36, pages/whisper/controller.dart:86-106",
    "/bilibili.im.interface.v1.ImInterface/SyncFetchSessionMsgs":"grpc/im.dart:45, grpc/url.dart:48, pages/whisper_detail/controller.dart:46-58,161",
    "/bilibili.im.interface.v1.ImInterface/SendMsg":"grpc/im.dart:12, grpc/url.dart:34, pages/whisper_detail/controller.dart:116",
    "/bilibili.community.service.dm.v1.DM/DmSegMobile":"grpc/dm.dart:9, grpc/url.dart:18",
    "wss://{host}/sub":"pages/live_room/controller_mixin/dm_stream.dart:48",
    "{server}/skipSegments":"http/sponsor_block.dart:78",
    "/web_im/v1/web_im/send_msg":"grpc/im.dart:12",
    "/svr_sync/v1/svr_sync/fetch_session_msgs":"grpc/im.dart:45",
    "/session_svr/v1/session_svr/get_sessions":"grpc/im.dart:64",
    "/account/v1/user/cards":"http/msg.dart:508",
    "/xlive/web-interface/v1/index/getList":"http/live.dart:225",
    "/xlive/web-interface/v1/webMain/getList":"http/live.dart:225",
    "/x/web-interface/search/type":"http/search.dart:80",
    "/x/player/playurl":"http/api.dart:20",
    "/pgc/player/web/playurl/html5":"http/api.dart:24",
    "/x/v2/dm/web/seg.so":"grpc/dm.dart:9",
    "/x/web-interface/view/detail":"http/video.dart:379",
}
changes = {
    "/x/web-interface/popular":"推荐用途", "/x/web-interface/archive/related":"推荐用途",
    "/pgc/season/index/result":"推荐用途", "/x/space/wbi/arc/search":"推荐用途与签名",
    "/x/web-interface/card":"个人资料参数，空间保留横幅",
    "/x/v2/view/like":"移动点赞与取消", "/x/v2/view/coin/add":"移动投币",
    "/x/feed/dislike":"移动推荐反馈",
    "/x/web-interface/archive/like":"旧会话 Web 点赞", "/x/web-interface/coin/add":"旧会话 Web 投币",
    "/x/web-interface/feedback/dislike":"Web 推荐反馈",
    "/session_svr/v1/session_svr/update_ack":"已读签名 GET",
    "/link_setting/v1/link_setting/set_msg_dnd":"免打扰表单", "/x/bplus/im/report/add":"举报表单",
    "/x/v2/reply/add":"评论字段", "/x/v2/reply/reply":"楼中楼上下文",
    "/x/web-interface/wbi/index/top/feed/rcmd":"V8 刷新类型", "/x/emote/user/panel/web":"表情上下文",
    "/x/polymer/web-dynamic/v1/detail":"动态详情", "/x/relation/blacks":"黑名单参数",
    "/x/v3/fav/resource/list":"收藏排序", "/x/web-interface/archive/relation":"互动状态查询",
    "/x/player/wbi/playurl":"取流上下文", "/ogv/player/playview":"取流上下文",
    "/pgc/player/web/v2/playurl":"旧接口签名", "/xlive/web-interface/v1/index/getList":"保留 HTTP 状态",
    "/x/msgfeed/":"未读或分页", "/x/sys-msg/":"系统通知分页", "/session_svr/v1/session_svr/single_unread":"授权与计数",
    "/x/relation/modify":"关注上下文", "/x/relation/fans":"粉丝路径与排序", "/x/relation/followings":"关注排序",
    "/x/web-interface/history/cursor":"历史游标", "/x/v3/fav/resource/batch-deal":"收藏表单",
    "/x/web-interface/wbi/search/type":"搜索来源页", "/xlive/web-ucenter/user/following":"直播关注分页",
    "/msg/send":"直播弹幕表单", "/xlive/web-room/v2/index/getRoomPlayInfo":"清晰度与线路",
    "/x/v2/feed/index":"已授权推荐账号默认使用移动请求，保留既有偏好和传输重试", "/x/passport-login/web/key":"传输重试",
}
post = set("""/pgc/web/follow/add /pgc/web/follow/del /x/v2/view/like /x/v2/view/coin/add /x/dynamic/feed/draw/upload_bfs /x/web-interface/archive/like /x/web-interface/coin/add
/x/v3/fav/resource/batch-deal /x/relation/modify /x/click-interface/web/heartbeat /x/v2/dm/post
/x/v2/history/delete /x/v2/history/toview/add /x/v2/history/toview/v2/dels /x/v2/reply/add /x/v2/reply/action
/x/web-interface/feedback/dislike /msg/send /login/exit/v2 /x/passport-login/login/sms
/x/passport-login/oauth2/refresh_token /x/passport-login/sms/send /x/passport-tv-login/qrcode/auth_code
/x/passport-tv-login/qrcode/poll /x/safecenter/captcha/pre /session_svr/v1/session_svr/remove_session
/session_svr/v1/session_svr/set_top /link_setting/v1/link_setting/set_msg_dnd
/web_im/v1/web_im/send_msg /x/bplus/im/report/add""".split())
# Findings are concrete comparisons, not a blanket pass for an endpoint.
findings = {
    "/bilibili.app.im.v1.im/SessionMain":"主账号移动授权，offsets 按类型保留 normal 与 top，仅展示私信。模拟测试",
    "/bilibili.im.interface.v1.ImInterface/SyncFetchSessionMsgs":"主账号，20 条，endSeqno 与 beginSeqno，保留末条游标后过滤撤回控制消息。模拟测试",
    "/bilibili.im.interface.v1.ImInterface/SendMsg":"主账号，文字、图片及撤回，新 UUID、单次写入。模拟测试，未实发",
    "/pgc/web/follow/add":"主账号 season_id、csrf 表单，成功更新本地追番状态，未实发",
    "/pgc/web/follow/del":"主账号 season_id、csrf 表单，成功取消本地追番状态，未实发",
    "/account/v1/user/cards":"私信补全仍按 uids 请求 cards，参考 imUserInfos，取人失败保留会话",
    "/bilibili.community.service.dm.v1.DM/DmSegMobile":"oid、type、segmentIndex 同源，默认随视频账号，已保存的关闭偏好保留。成功包附带等待只限制下次请求",
    "/login/exit/v2":"按账号提交 biliCSRF，成功才移除本地双授权，另有仅本机退出。真实退出未执行",
    "/pgc/player/web/playurl/html5":"兼容媒体路径，参考为 PGC 播放接口，未证明等价",
    "/pgc/season/index/condition":"影视 index_type 与 type 传入筛选项解析，模拟器返回筛选菜单",
    "/pgc/view/web/season":"按 season_id 或 ep_id 读取 result 及剧集，授权归属有差异",
    "/pgc/view/web/season/user/status":"season_id 读取 result.progress，使用历史账号，区别于取流账号",
    "/pgc/web/timeline":"本项目组合番剧及国创七天，参考 types 可选，模拟器有七日栏",
    "/xlive/web-room/v1/index/getH5InfoByRoom":"H5 房间与主播、观看文案，和取流分别加载，状态由取流检查",
    "/session_svr/v1/session_svr/get_sessions":"无移动租约的兼容分支，Web end_ts 分页",
    "/session_svr/v1/session_svr/remove_session":"talker_id、session_type 和双 CSRF 签名表单，未实发",
    "/session_svr/v1/session_svr/set_top":"op_type 区分置顶与取消，签名表单，未实发",
    "/svr_sync/v1/svr_sync/fetch_session_msgs":"无移动租约的兼容分支，Web 序号翻页",
    "/web_im/v1/web_im/send_msg":"无移动租约的兼容分支，签名 Web 表单，未实发",
    "/x/click-interface/web/heartbeat":"历史用途，按 cid、played_time 及影视字段写入，合并进度，未实发",
    "/x/dynamic/feed/draw/upload_bfs":"multipart 的 file_up、biz、csrf，上传回包先核对账号版本",
    "/x/frontend/finger/spi":"无登录凭据取 b_3、b_4，本地补 b_nut。登录游客独立轮换",
    "/x/passport-login/login/sms":"验证码按非空数字提交，公钥和提交共用登录等待，保留同 UID 双授权，待真人",
    "/x/passport-login/sms/send":"保留本地号码全部数字。发码独立计时，挑战见 ACCOUNT_AUTH.md，待真人",
    "/x/passport-tv-login/qrcode/auth_code":"签名查询与空 POST，local_id 可由已有配置指定，独立验收包已实际取码",
    "/x/passport-tv-login/qrcode/poll":"实际扫码成功，保存前核对双授权，服务端过期码和本地超时另有单测",
    "/x/player/playurl":"HTML5 兼容及诊断，参考主路径为 WBI，不能等同主路径",
    "/x/player/videoshot":"bvid、cid、index=1，视频用途，预览仅取所需雪碧图",
    "/x/player/wbi/v2":"签名参数覆盖 aid、bvid、cid、season_id、ep_id，历史用途，解析字幕与进度",
    "/x/polymer/web-dynamic/v1/feed/all":"按 host_mid 或 type 及 offset 请求，拒绝不自动重发，保留服务器等待，空页续读与缓存另核",
    "/x/polymer/web-dynamic/v1/feed/space":"空间 WBI、来源页与设备上下文，空页回退和本地冷却不同",
    "/x/safecenter/captcha/pre":"空表单取挑战，WebView 由本人完成，未代验",
    "/x/space/bangumi/follow/list":"type 分番剧影视，参考按 pn，本地另带 ps=20 或 24，短页终止待实测",
    "/x/space/top/arc":"携带 vmid 展示指定用户置顶，参考调用未传 vmid，响应形态需核验",
    "/x/v2/dm/post":"普通弹幕表单按分 P 发送，微秒时间戳，未实发",
    "/x/v2/dm/web/seg.so":"本地 Web 分段备用，参考活动实现是 gRPC。模拟器弹幕列表可越过进度",
    "/x/v2/history/delete":"business 与顶层 kid 组成删除标识，jsonp、csrf 和当前账号请求头，单次写入，拦截测试",
    "/x/v2/history/toview/add":"aid 与 csrf 的表单，单次写入，未实发",
    "/x/v2/history/toview/v2/dels":"resources 与 csrf 的表单，单次写入，未实发",
    "/x/v2/history/toview/web":"WBI 含 viewed、asc、need_split、web_location，页大小 20",
    "/x/v2/reply":"登录主评论按 sort、pn、ps 请求，本项目主账号负责互动",
    "/x/v2/reply/action":"type、oid、rpid、action、csrf 表单，未实发",
    "/x/v2/reply/main":"游客无 Cookie，mode 与 pagination_str 对应参考动态拼接路径，模拟器显示评论",
    "/x/v3/fav/folder/created/list-all":"up_mid 取全部文件夹，视频场景增加 rid 和 type，解析 fav_state",
    "/x/web-interface/nav":"检查登录与 WBI 图片，游客 -101 不据此退出已登录的其它账号",
    "/x/web-interface/nav/stat":"登录后补充统计，迟到结果检查会话，待真人",
    "/x/web-interface/search/type":"本地未签名兼容分支，参考默认签名搜索，未证明等价",
    "/x/web-interface/suggest":"WBI 的 term、highlight、spmid、web_location，取 result.tag",
    "/x/web-interface/view/detail":"本地相关推荐为空时补查，参考主详情走 WBI，待核",
    "/x/web-interface/view/detail/tag":"bvid 和可选 cid，解析数组，播放器显示标签",
    "/x/web-interface/wbi/view":"按 bvid 或 aid 取详情及分 P，本项目主账号与参考 heartbeat 分配不同",
    "/xlive/web-interface/v1/webMain/getList":"本地备用公开列表，参考移动推荐以 feed 返回，未等价",
    "/xlive/web-room/v1/dM/gethistory":"roomid 和直播来源页，历史仅作补充，当前走公开客户端",
    "/xlive/web-room/v1/index/getDanmuInfo":"WBI id、web_location，凭据与房间按主账号绑定",
    "https://static.geetest.com/static/js/fullpage.0.0.0.js":"bind 弹窗，主框架消息端口接收结果，待真人复验",
    "https://api.geetest.com/gettype.php":"gt 与时间戳 JSONP 回调，双资源就绪后启动，待真人复验",
    "wss://{host}/sub":"tcp/live.dart:174,183-193,244-264,290-301，v3 Brotli 兼容 zlib，顺序建连、30 秒心跳。模拟器已收实时消息",
    "{server}/skipSegments":"使用摘要前缀与本地匹配，参考发送 videoID、cid，保留隐私保护",
}
def protocol_check(path):
    if path.startswith("/bilibili."):
        return "默认 HD 2001100，两个 protobuf 版本字段和 UA 已核对，真实设备保留"
    if path in ("/x/passport-login/login/sms","/x/passport-login/sms/send"):
        return "HD 2001100，统计 2.0.1，待本人短信复测"
    if path == "/x/v2/feed/index":
        return "默认 android_i 8430300，统计 8.43.0，HD UA"
    if path.startswith(("/x/passport-tv-login/","/x/safecenter/")) or path == "/x/passport-login/web/key":
        return "默认公共请求头，不传 APK build"
    if path == "/x/feed/dislike": return "移动反馈 build=1，http/video.dart:578"
    if path.startswith(("/x/msgfeed/","/x/sys-msg/","/session_svr/","/svr_sync/","/web_im/","/link_setting/","/x/bplus/")):
        return "Web 消息链路，build=0 或省略，参照 http/msg.dart"
    if path == "/x/web-interface/wbi/index/top/feed/rcmd":
        return "首页 V8，version=1 为接口参数，http/video.dart:78–89"
    if path == "/x/passport-login/oauth2/refresh_token": return "未定位上游同路径，保留客户端归属"
    return "未发现直接使用 APK 构建号，其他差异见审查状态"

out = ["# 网络接口覆盖矩阵", "", "本项目位置相对 app/src/main/java/ink/tooru/bicobico，参考位置相对 PiliPlus lib。按路径聚合，包含探测和兼容分支。调用点为静态候选，页面只列首个命中。局部修复范围见 NETWORK_REVIEW.md。", "",
       "方法 | 主机 | 路径 | 本项目 | http/api.dart | 参考调用或同功能候选 | 页面候选 | 审查状态 | 默认版本字段复查","---|---|---|---|---|---|---|---|---"]
for path,sites in sorted(routes.items()):
    keys = refs[path]
    calls = [v for k,_ in keys for v in uses[k]]
    pages = [v for loc in calls for v in callers[methods.get(loc)]]
    status = "同路径待逐链核验" if calls else "暂未定位活动实现"
    if path in other:
        status = "同功能候选，协议待核" if path not in ("/x/frontend/finger/spi","wss://{host}/sub","{server}/skipSegments") and not path.startswith("/bilibili.") else "已定位，待逐链核验"
        calls.append(other[path])
    for prefix,change in changes.items():
        if path.startswith(prefix): status = "局部修复 · "+change
    if path in findings: status = findings[path]
    method = "POST" if path in post else "GET"
    if path.startswith("/bilibili."): method = "gRPC"
    if path.startswith("wss:"): method = "WS"
    out.append(" | ".join([method,host(path),path,", ".join(sites),", ".join(f"{k}:{n}" for k,n in keys) or "—",", ".join(calls) or "—",next(iter(pages),"—"),status,protocol_check(path)]))
print(len(routes),len(edges))
out += ["","## 独立传输、WebView 和图像调用点","",*("- "+x for x in edges)]
Path("NETWORK_INVENTORY.md").write_text("\n".join(out)+"\n", encoding="utf8")
