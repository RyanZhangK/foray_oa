import json, uuid, urllib.request, urllib.parse, urllib.error
from lib import BASE, QARedirectRejected, qa_urlopen

def mp(path, token, fields, filename, content, ctype, timeout=60):
    b='----QA'+uuid.uuid4().hex
    body=b''
    for k,v in fields.items():
        body += ('--%s\r\nContent-Disposition: form-data; name="%s"\r\n\r\n%s\r\n' % (b,k,v)).encode('utf-8')
    fname=urllib.parse.quote(filename)
    body += ('--%s\r\nContent-Disposition: form-data; name="file"; filename="%s"; filename*=UTF-8\'\'%s\r\nContent-Type: %s\r\n\r\n' % (b, fname, fname, ctype)).encode('utf-8')
    body += content + ('\r\n--%s--\r\n' % b).encode()
    req=urllib.request.Request(BASE+path, data=body, method='POST',
        headers={"tenant-id":"1","Authorization":"Bearer "+token,"Content-Type":"multipart/form-data; boundary="+b})
    try:
        with qa_urlopen(req, timeout=timeout) as r:
            raw=r.read(); st=r.status
    except QARedirectRejected:
        return {"http": 0, "code": -1, "msg": "QA HTTP target/redirect rejected"}
    except urllib.error.HTTPError as e:
        raw=e.read(); st=e.code
    try: p=json.loads(raw.decode())
    except Exception: p={"code":-2,"msg":raw[:300].decode('utf-8','replace')}
    p["http"]=st
    return p
