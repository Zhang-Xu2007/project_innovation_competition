"""Local demo only. One SQLite transaction per request."""
import hmac, time
import base64, hashlib, json, sqlite3, secrets, threading, pathlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB=pathlib.Path(__file__).with_name("studio.db")
lock=threading.Lock()
def connect():
    c=sqlite3.connect(DB)
    c.row_factory=sqlite3.Row
    c.execute("pragma foreign_keys=on")
    return c

def init():
    c=connect()
    c.executescript("""
    create table if not exists users(id integer primary key,token text unique,name text);
    create table if not exists posts(id integer primary key autoincrement,author integer references users,
      title text,body text,layout text,reuse integer,created text default current_timestamp);
    create table if not exists photos(id integer primary key autoincrement,p integer references posts on delete cascade,pic blob);
    create table if not exists marks(u integer,p integer references posts on delete cascade,k text,primary key(u,p,k));
    create table if not exists comments(id integer primary key,p integer references posts on delete cascade,u integer,msg text);
    create table if not exists credentials(u integer primary key,account text unique,salt blob,hash blob);
    create table if not exists relations(u integer,v integer,primary key(u,v));
    create table if not exists sessions(token text primary key,u integer,expiry integer);
    """)
    if "scope" not in [x[1] for x in c.execute("pragma table_info(posts)")]:
        c.execute("alter table posts add column scope text default 'private'")
        c.commit()
    if "paper" not in [x[1] for x in c.execute("pragma table_info(posts)")]:
        c.execute("alter table posts add column paper text default ''")
        c.commit()
    c.close()

def field(d,k,n):
    x=d.get(k)
    if not isinstance(x,str) or not 0<len(x.strip())<=n: raise ValueError(k)
    return x.strip()

def action(c,d,t):
    op=d.get("op")
    tokenhash=hashlib.sha256(t.encode()).hexdigest()
    if op in ("register","login"):
        pwd=field(d,"password",128).encode()
        if len(pwd)<8: raise ValueError
        if op=="register":
            name=field(d,"name",16)
            uid=c.execute("insert into users(name) values (?)",(name,)).lastrowid
            account="P"+secrets.token_hex(5).upper()
            salt=secrets.token_bytes(16)
            c.execute("insert into credentials values (?,?,?,?)",(uid,account,salt,hashlib.scrypt(pwd,salt=salt,n=16384,r=8,p=1)))
        else:
            account=field(d,"account",20).upper()
            row=c.execute("select * from credentials join users on u=users.id where account=?",(account,)).fetchone()
            if not row or not hmac.compare_digest(row["hash"],hashlib.scrypt(pwd,salt=row["salt"],n=16384,r=8,p=1)): raise PermissionError
            uid,name=row["u"],row["name"]
        token=secrets.token_hex(32)
        c.execute("insert into sessions values(?,?,?)",(hashlib.sha256(token.encode()).hexdigest(),uid,int(time.time())+2592000))
        return dict(token=token,account=account,name=name)
    row=c.execute("select u from sessions where token=? and expiry>?",(tokenhash,int(time.time()))).fetchone()
    if not row:raise PermissionError
    u=row[0]
    if op=="logout":
        c.execute("delete from sessions where token=?",(tokenhash,))
        return {"ok":True}
    if op in ("add","remove","accept"):
        contact=c.execute("select u from credentials where account=?",(field(d,"account",20).upper(),)).fetchone()
        if not contact or contact[0]==u:raise ValueError
        v=contact[0]
        if op=="remove":
            c.execute("delete from relations where (u=? and v=?) or (u=? and v=?)",(u,v,v,u))
        else:
            if op=="accept" and not c.execute("select 1 from relations where u=? and v=?",(v,u)).fetchone():raise PermissionError
            c.execute("insert or ignore into relations values(?,?)",(u,v))
    sent={x[0] for x in c.execute("select v from relations where u=?",(u,))}
    received={x[0] for x in c.execute("select u from relations where v=?",(u,))}
    friends=sent & received
    if op in ("contacts","add","accept","remove"):
        return dict(people=[dict(c.execute("select name,account from credentials join users on users.id=u where u=?",(v,)).fetchone(),
            state="好友" if v in friends else "已申请" if v in sent else "待接受") for v in sorted(sent|received)])
    def allowed(post):
        return post and (post["author"]==u or post["scope"]=="public" or post["scope"]=="friends" and post["author"] in friends)
    if op=="publish":
        layout=field(d,"layout",20)
        pics=d.get("pics")
        limit={"WECHAT_GRID":9,"TIKTOK_FLOW":9,"DOUYIN_FLOW":9,"JOURNAL":6}.get(layout,0)
        if not isinstance(pics,list) or not 1<=len(pics)<=limit: raise ValueError
        p=c.execute("insert into posts(author,title,body,layout,reuse) values(?,?,?,?,?)",
          (u,field(d,"title",48),field(d,"body",600),layout,int(d.get("reuse") is True))).lastrowid
        scope=field(d,"scope",10)
        if scope not in ("public","friends","private"):raise ValueError
        c.execute("update posts set scope=? where id=?",(scope,p))
        if d.get("reuse") is True and d.get("paper"):
            paper=json.loads(field(d,"paper",1024))
            if not isinstance(paper,dict): raise ValueError
            values={k:int(paper[k]) for k in ("inset","radius","color","ink")}
            if not 0<=values["inset"]<=140 or not 0<=values["radius"]<=160: raise ValueError
            if any(not -2147483648<=values[k]<=2147483647 for k in ("color","ink")): raise ValueError
            for k,hi in (("layout",4),("grade",5),("fx",4)):
                values[k]=max(0,min(hi,int(paper.get(k,0))))
            values.update(id="community/style",label="同款",author="",version=1)
            c.execute("update posts set paper=? where id=?",(json.dumps(values),p))
        for data in pics:
            raw=base64.b64decode(data,validate=True)
            if len(raw)>600000 or not raw.startswith(b'\xff\xd8') or not raw.endswith(b'\xff\xd9') or b'Exif\0\0' in raw: raise ValueError
            c.execute("insert into photos(p,pic) values(?,?)",(p,raw))
        return dict(id=p)
    if op=="feed":
        rows=c.execute("""select posts.*,name,account from posts join users on users.id=author join credentials on credentials.u=author
          where posts.id<? and not exists(select 1 from marks where p=posts.id and u=? and k='report')
          and (?=0 or author=?) and (?=0 or exists(select 1 from marks where p=posts.id and u=? and k='save'))
          order by posts.id desc""",(int(d.get('before',2**62)),u,int(bool(d.get('mine'))),u,int(bool(d.get('saved'))),u))
        out=[]
        for r in rows:
            if not allowed(r) or d.get("contacts") and r["author"] not in friends:continue
            if d.get("profile") and r["account"]!=d["profile"]:continue
            if d.get("templates") and not r["reuse"]:continue
            if len(out)>=20:break
            obj=dict(r)
            p=r["id"]
            if not obj["reuse"]: obj["paper"]=""
            obj["mine"]=r["author"]==u
            obj["pics"]=[x[0] for x in c.execute("select id from photos where p=? order by id",(p,))]
            for k in ("like","save"):
                obj[k]=bool(c.execute("select 1 from marks where p=? and u=? and k=?",(p,u,k)).fetchone())
            obj["likes"]=c.execute("select count(*) from marks where p=? and k='like'",(p,)).fetchone()[0]
            obj["comments"]=[dict(x) for x in c.execute("select name,msg from comments join users on users.id=u where p=? order by comments.id desc limit 30",(p,))]
            out.append(obj)
        return dict(posts=out)
    if op=="photo":
        r=c.execute("select pic,author,scope from photos join posts on posts.id=photos.p where photos.id=?",(int(d["id"]),)).fetchone()
        if not allowed(r): raise PermissionError
        return dict(data=base64.b64encode(r[0]).decode())
    p=int(d["id"])
    if not allowed(c.execute("select author,scope from posts where id=?",(p,)).fetchone()):raise PermissionError
    if op=="delete":
        if not c.execute("delete from posts where id=? and author=?",(p,u)).rowcount: raise PermissionError
    elif op=="comment":
        c.execute("insert into comments(p,u,msg) values(?,?,?)",(p,u,field(d,"msg",180)))
    elif op in ("like","save","report"):
        sql="insert or ignore into marks(u,p,k) values(?,?,?)" if op=="report" or d.get("on") is True else "delete from marks where u=? and p=? and k=?"
        c.execute(sql,(u,p,op))
    else: raise ValueError
    return {"ok":True}

def run(d,t=""):
    with lock:
        c=connect()
        try:
            with c: return action(c,d,t)
        finally: c.close()

class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            self.connection.settimeout(12)
            n=int(self.headers.get("Content-Length",0))
            if self.path!="/api" or not 0<n<=8000000: raise ValueError
            data=json.loads(self.rfile.read(n))
            if not isinstance(data,dict): raise ValueError
            result=run(data,self.headers.get("Authorization",""))
            status=200
        except PermissionError: status,result=403,{}
        except (ValueError,KeyError,TypeError,OverflowError,sqlite3.IntegrityError): status,result=400,{}
        payload=json.dumps(result,ensure_ascii=False).encode()
        self.send_response(status)
        self.send_header("Content-Type","application/json; charset=utf-8")
        self.send_header("Content-Length",str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

if __name__=="__main__":
    init()
    print("Community: http://127.0.0.1:8765/api",flush=True)
    ThreadingHTTPServer(("127.0.0.1",8765),Handler).serve_forever()

