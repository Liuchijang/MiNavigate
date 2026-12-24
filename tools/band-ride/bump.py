import io,re,sys
p='band/src/manifest.json'; s=io.open(p,encoding='utf8',newline='').read()
v=re.search(r'"versionName": "1\.8\.(\d+)"',s); c=int(re.search(r'"versionCode": (\d+)',s)[1]); n=int(v[1])
s=s.replace(v[0],'"versionName": "1.8.%d"'%(n+1)).replace('"versionCode": %d'%c,'"versionCode": %d'%(c+1)); io.open(p,'w',encoding='utf8',newline='').write(s)
p='band/src/common/protocol.js'; s=io.open(p,encoding='utf8',newline='').read(); assert "'1.8.%d'"%n in s
io.open(p,'w',encoding='utf8',newline='').write(s.replace("'1.8.%d'"%n,"'1.8.%d'"%(n+1))); print(c+1)
