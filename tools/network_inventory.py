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
        if re.search(r"newCall\(|newWebSocket\(|\.execute\(|ImageLoader\.Builder|HttpDataSource\.Factory\(|\.loadDataWithBaseURL|\.loadUrl\(|\.openConnection\(|AsyncImage\(|rememberAsyncImagePainter\(",line):
            edges.append(loc)
        paths = re.findall(r'(?:"|\$API|\$LIVE|https?://[\w.$-]+)(/?(?:x|xlive|room|msg|pgc|ogv|login|session_svr|link_setting|web_im|account|svr_sync|bilibili\.community[\w.]+)/[\w./-]+)',line)
        for base,name in [("qr","/x/passport-tv-login/qrcode/"),("passport","/x/passport-login/")]:
            paths.extend(name+x for x in re.findall(base+r'\+"([\w/]+)"',line))
        if '"reply?sort=' in line: paths.extend(["/x/v2/reply","/x/v2/reply/reply"])
        if 'append("/x/msgfeed/")' in line: paths.extend("/x/msgfeed/"+x for x in ("reply","at","like"))
        if 'wss://' in line: paths.append("wss://{host}/sub")
        if '/skipSegments' in line: paths.append("{server}/skipSegments")
        for external in ("https://static.geetest.com/static/tools/gt.js","https://dns.alidns.com/resolve"):
            if external in line: paths.append(external)
        for path in paths:
            if path in ("login/sms","/login/sms") or path.endswith("/") or f.name=="Accounts.kt": continue
            key = path if "{" in path or "://" in path else "/"+path.lstrip("/")
            if loc not in routes[key]: routes[key].append(loc)
# Hosts for relative paths are selected by WebRequests, Session and MobileAuth.
def host(path):
    if "://" in path or "{" in path: return ""
    if path.startswith(("/x/passport-","/login/","/x/safecenter/")): return "passport.bilibili.com"
    if path.startswith(("/xlive/","/room/","/msg/")): return "api.live.bilibili.com"
    if path.startswith(("/account/","/session_svr/","/link_setting/","/svr_sync/","/web_im/","/x/bplus/")): return "api.vc.bilibili.com"
    if path.startswith("/x/sys-msg/"): return "message.bilibili.com"
    if path.startswith(("/bilibili.","/x/v2/feed/")): return "app.bilibili.com"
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
    "https://static.geetest.com/static/tools/gt.js":"pages/login/geetest/geetest_webview_dialog.dart:30, http/login.dart:354",
    "/x/web-interface/archive/like":"http/video.dart:526",
    "/x/web-interface/coin/add":"http/video.dart:446",
    "/x/web-interface/feedback/dislike":"http/video.dart:572",
    "/x/v2/reply/main":"http/reply.dart:31",
    "/bilibili.community.service.dm.v1.DM/DmSegMobile":"grpc/dm.dart:9, grpc/url.dart:18",
    "wss://{host}/sub":"pages/live_room/controller_mixin/dm_stream.dart:48",
    "{server}/skipSegments":"http/sponsor_block.dart:78",
    "/web_im/v1/web_im/send_msg":"grpc/im.dart:12",
    "/svr_sync/v1/svr_sync/fetch_session_msgs":"grpc/im.dart:45",
    "/session_svr/v1/session_svr/get_sessions":"grpc/im.dart:64",
    "/account/v1/user/cards":"http/msg.dart:508",
    "/xlive/web-interface/v1/index/getList":"http/live.dart:225",
    "/xlive/web-interface/v1/webMain/getList":"http/live.dart:225",
    "/room/v1/Room/get_info":"http/live.dart:120",
    "/x/web-interface/search/type":"http/search.dart:80",
    "/x/player/playurl":"http/api.dart:20",
    "/pgc/player/web/playurl/html5":"http/api.dart:24",
    "/x/v2/dm/web/seg.so":"grpc/dm.dart:9",
    "/x/web-interface/view/detail":"http/video.dart:379",
}
changes = {
    "/x/msgfeed/":"未读或分页", "/x/sys-msg/":"系统通知分页", "/session_svr/v1/session_svr/single_unread":"授权与计数",
    "/x/relation/modify":"关注上下文", "/x/relation/fans":"粉丝路径与排序", "/x/relation/followings":"关注排序",
    "/x/web-interface/history/cursor":"历史游标", "/x/v3/fav/resource/batch-deal":"收藏表单",
    "/x/web-interface/wbi/search/type":"搜索来源页", "/xlive/web-ucenter/user/following":"直播关注分页",
    "/msg/send":"直播弹幕表单", "/xlive/web-room/v2/index/getRoomPlayInfo":"清晰度与线路",
    "/x/v2/feed/index":"传输重试", "/x/passport-login/web/key":"传输重试",
}
post = set("""/x/dynamic/feed/draw/upload_bfs /x/web-interface/archive/like /x/web-interface/coin/add
/x/v3/fav/resource/batch-deal /x/relation/modify /x/click-interface/web/heartbeat /x/v2/dm/post
/x/v2/history/toview/add /x/v2/history/toview/v2/dels /x/v2/reply/add /x/v2/reply/action
/x/web-interface/feedback/dislike /msg/send /login/exit/v2 /x/passport-login/login/sms
/x/passport-login/oauth2/refresh_token /x/passport-login/sms/send /x/passport-tv-login/qrcode/auth_code
/x/passport-tv-login/qrcode/poll /x/safecenter/captcha/pre /session_svr/v1/session_svr/remove_session
/session_svr/v1/session_svr/set_top /session_svr/v1/session_svr/update_ack /link_setting/v1/link_setting/set_msg_dnd
/web_im/v1/web_im/send_msg /x/bplus/im/report/add""".split())
out = ["# 网络接口覆盖矩阵", "", "本项目位置相对 app/src/main/java/ink/tooru/bicobico，参考位置相对 PiliPlus lib。按路径聚合，包含探测和兼容分支。调用点为静态候选，页面只列首个命中。局部修复范围见 NETWORK_REVIEW.md。", "",
       "方法 | 主机 | 路径 | 本项目 | http/api.dart | 参考调用或同功能候选 | 页面候选 | 审查状态","---|---|---|---|---|---|---|---"]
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
    method = "POST" if path in post else "GET"
    if path.startswith("/bilibili."): method = "gRPC"
    if path.startswith("wss:"): method = "WS"
    out.append(" | ".join([method,host(path),path,", ".join(sites),", ".join(f"{k}:{n}" for k,n in keys) or "—",", ".join(calls) or "—",next(iter(pages),"—"),status]))
print(len(routes),len(edges))
out += ["","## 独立传输、WebView 和图像调用点","",*("- "+x for x in edges)]
Path("NETWORK_INVENTORY.md").write_text("\n".join(out)+"\n", encoding="utf8")
