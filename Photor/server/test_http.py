import community as api, tempfile, threading, json, base64
from urllib.request import Request,urlopen
from urllib.error import HTTPError
from pathlib import Path
with tempfile.TemporaryDirectory() as tmp:
    api.DB=Path(tmp)/"demo.db"
    api.init()
    srv=api.ThreadingHTTPServer(("127.0.0.1",0),api.Handler)
    threading.Thread(target=srv.serve_forever,daemon=True).start()
    def post(t,op,**kw):
        req=Request("http://127.0.0.1:%d/api"%srv.server_port,json.dumps(dict(op=op,**kw)).encode(),{"Authorization":t})
        try:
            with urlopen(req,timeout=5) as r:return json.load(r)
        except HTTPError as e:return e.code
    users=[post("","register",name=name,password="demo-test-123") for name in ("小林","小刘","小王")]
    a,b,c=[x["token"] for x in users]
    aa,bb=[x["account"] for x in users[:2]]
    assert post("","login",account=aa,password="invalid123")==403
    assert post("","login",account=aa,password="demo-test-123")["name"]=="小林"
    assert post("","feed")==403
    data=base64.b64encode(Path(__file__).with_name("test.jpg").read_bytes()).decode()
    args=dict(scope="public",title="校园",body="毕业",layout="WECHAT_GRID",reuse=True,paper=json.dumps(dict(inset=30,radius=20,color=-1,ink=-2,grade=2,layout=3,fx=1,privateURI="do-not-send")))
    assert post(a,"publish",pics=[data,"oops"],**args)==400
    assert post(a,"feed")["posts"]==[]
    p=post(a,"publish",pics=[data,data],**args)["id"]
    item=post(b,"feed")["posts"][0]
    assert json.loads(item["paper"])["inset"]==30 and "privateURI" not in item["paper"]
    assert json.loads(item["paper"])["grade"]==2 and json.loads(item["paper"])["layout"]==3
    assert post(b,"feed",templates=True)["posts"][0]["id"]==p
    assert item["reuse"] and not item["mine"] and len(item["pics"])==2
    assert post(b,"photo",id=item["pics"][0])["data"]==data
    assert post(b,"delete",id=p)==403
    for op in ("like","like","save"):post(b,op,id=p,on=True)
    post(b,"comment",id=p,msg="好看")
    item=post(a,"feed",mine=True)["posts"][0]
    assert item["likes"]==1 and item["comments"][0]["msg"]=="好看"
    assert len(post(b,"feed",saved=True)["posts"])==1
    post(b,"save",id=p,on=False)
    assert not post(b,"feed",saved=True)["posts"]
    post(b,"report",id=p)
    assert not post(b,"feed")["posts"]
    assert post(a,"delete",id=p)["ok"]
    assert not post(a,"feed")["posts"]
    args["scope"]="friends"
    p=post(a,"publish",pics=[data],**args)["id"]
    photo=post(a,"feed")["posts"][0]["pics"][0]
    assert post(b,"photo",id=photo)==403
    assert post(b,"add",account=aa)["people"][0]["state"]=="已申请"
    assert not post(b,"feed")["posts"]
    assert post(a,"accept",account=bb)["people"][0]["state"]=="好友"
    assert post(b,"photo",id=photo)["data"]==data
    assert post(c,"comment",id=p,msg="x")==403
    assert not post(c,"feed",profile=aa)["posts"]
    args["scope"]="private"
    post(a,"publish",pics=[data],**args)
    assert len(post(b,"feed")["posts"])==1
    post(a,"remove",account=bb)
    assert post(b,"photo",id=photo)==403
    assert post(a,"logout")["ok"] and post(a,"feed")==403
    srv.shutdown()
    srv.server_close()
    print("PASS: three accounts, audience checks, login, contacts, API access, rollback, photos, template, permissions, interactions, report, deletion")
