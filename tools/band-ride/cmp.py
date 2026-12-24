import re,sys
for f in sys.argv[1:]:
    seen=set(); T=[];n=0;t=0
    for l in open(f,encoding='utf8',errors='replace'):
        m=re.search(r'band: stall (\d+) (\w+): (.*)',l)
        if m and m[0] not in seen: seen.add(m[0]); T.append(int(m[1]))
        q=re.search(r'rode: turning (\d+) steps, avg (\d+)',l)
        if q and q[0] not in seen: seen.add(q[0]); n+=int(q[1]); t+=int(q[1])*int(q[2])
    T=T[2:]; print(f[-8:],'turning avg',t//max(1,n),'over',n,'| after start: stops>400:',sum(x>400 for x in T),'>600:',sum(x>600 for x in T),'worst',sorted(T)[-4:])
