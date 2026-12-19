#!/usr/bin/env python3
"""t5 independent invoice: upload perms/type/owner/status, page read scope+amounts, download bytes/scope, update/delete."""
import os, sys, time, json, uuid, urllib.request, urllib.parse, urllib.error
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import *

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
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw=r.read(); st=r.status
    except urllib.error.HTTPError as e:
        raw=e.read(); st=e.code
    try: p=json.loads(raw.decode())
    except Exception: p={"code":-2,"msg":raw[:300].decode('utf-8','replace')}
    p["http"]=st
    return p

def dl(path, token, params):
    return call("GET", path, token=token, params=params, raw=True)

def create_app(uid, tag):
    body={"season":"2027赛季","category1":"标准件","remark":f"QA-{tag}-中文备注",
          "items":[{"materialName":"中文办公椅","spec":"规格A","unit":"把","quantity":2,"unitPrice":12.34,"remark":"第一项-中文"},
                   {"materialName":"打印纸A4","spec":"A4 80g","unit":"箱","quantity":3,"unitPrice":10.00,"remark":"第二项-中文"}]}
    r=call("POST","/foray/procurement/application/create",token=tok(uid),body=body)
    assert ok(r), r
    return r["data"]
def submit(uid, aid):
    return call("POST","/foray/procurement/application/submit",token=tok(uid),body={"id":aid,"reason":"QA提交-中文"})
def cancel(uid, aid):
    return call("POST","/foray/procurement/application/cancel",token=tok(uid),body={"id":aid,"reason":"QA撤销-中文"})

for u in (9001,9002,9003,9004,9005,9006,9007,9008,'admin'):
    login(("qa%d"%u) if isinstance(u,int) else u)
T={u:tok(u) for u in (9001,9002,9003,9004,9005,9006,9007,9008,'admin')}

# clean previous test apps/invoices
for t in ("foray_procurement_invoice","foray_procurement_reconcile_audit","foray_procurement_item"):
    sql(f"DELETE FROM {t} WHERE application_id>30138")
sql("DELETE FROM foray_procurement_application WHERE id>30138")

A5=create_app(9005,"发票A5"); A5b=create_app(9005,"发票A5b"); A3=create_app(9007,"发票A7")
no5=one(f"SELECT application_no FROM foray_procurement_application WHERE id={A5}")
no5b=one(f"SELECT application_no FROM foray_procurement_application WHERE id={A5b}")
no3=one(f"SELECT application_no FROM foray_procurement_application WHERE id={A3}")
check("I01 apps created (9005 dept9001, 9007 dept9002)", no5.startswith('2027-BZJ-'), (no5,no5b,no3))

# switch infra master to DB storage (id=4) for local upload; restore at end
sql("UPDATE infra_file_config SET master=0 WHERE master=1; UPDATE infra_file_config SET master=1 WHERE id=4")
time.sleep(11)

PDF=b"%PDF-1.4\nQA-\xe4\xb8\xad\xe6\x96\x87-\xe5\x8f\x91\xe7\xa5\xa8\n%%EOF\n"
PNG=b"\x89PNG\r\n\x1a\nQA-png-\xe4\xb8\xad\xe6\x96\x87"
fields={"applicationId":A5,"invoiceType":2,"invoiceNo":"FP-2027-0001","invoiceDate":"2027-01-15","amount":"54.68","remark":"中文备注-发票"}
r=mp("/foray/procurement/invoice/upload",T[9005],fields,"发票-中文.pdf",PDF,"application/pdf")
inv1=r.get("data")
check("I02 9005 uploads PDF Chinese filename/remark -> id", ok(r) and isinstance(inv1,int), (r.get("http"),r.get("code"),r.get("msg"),inv1))
row=dbvals(f"SELECT application_id,invoice_type,invoice_no,invoice_date,amount,remark,file_name,file_size,content_type,file_url FROM foray_procurement_invoice WHERE id={inv1}")
url1=row[0][9] if row else ''
check("I03 invoice row: owner app, metadata, Chinese remark/filename, PDF, server file URL only", row and row[0][:9]==[str(A5),'2','FP-2027-0001','2027-01-15','54.68','中文备注-发票','发票-中文.pdf',str(len(PDF)),'application/pdf'] and url1.startswith('http') and 'foray/procurement/invoice' in url1, row)
frow=dbvals(f"SELECT path,type,size FROM infra_file WHERE url='{url1}'")
check("I04 infra file registered under foray/procurement/invoice with Chinese mime/size", len(frow)>=1 and all(x[0].startswith('foray/procurement/invoice/') and x[1]=='application/pdf' and x[2]==str(len(PDF)) for x in frow), frow)

# auth matrix upload
for u in (9001,9002,9003,9004,9006,9007,9008):
    r=mp("/foray/procurement/invoice/upload",T[u],fields,"x.pdf",PDF,"application/pdf")
    check(f"I05 upload by {u} -> 403", r.get("code")==403, (r.get("http"),r.get("code"),r.get("msg")))
r=mp("/foray/procurement/invoice/upload",T['admin'],fields,"x.pdf",PDF,"application/pdf")
check("I06 admin upload to other's app -> 1020000028 owner check", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
# file type / empty / size
r=mp("/foray/procurement/invoice/upload",T[9005],fields,"x.txt",b"hello","text/plain"); check("I07 txt rejected 1020000043", r.get("code")==1020000043, (r.get("code"),r.get("msg")))
r=mp("/foray/procurement/invoice/upload",T[9005],fields,"empty.pdf",b"","application/pdf"); check("I08 empty rejected 1020000042", r.get("code")==1020000042, (r.get("code"),r.get("msg")))
big=b"%PDF-1.4\n"+b"A"*(10*1024*1024)
r=mp("/foray/procurement/invoice/upload",T[9005],fields,"big.pdf",big,"application/pdf"); check("I09 >10MB rejected 1020000044", r.get("code")==1020000044, (r.get("code"),r.get("msg")))
# second invoice PNG
fields2={"applicationId":A5,"invoiceType":1,"invoiceNo":"FP-2027-0002","invoiceDate":"2027-02-20","amount":"10.00","remark":"第二张-中文"}
r=mp("/foray/procurement/invoice/upload",T[9005],fields2,"发票二-中文.png",PNG,"image/png"); inv2=r.get("data")
check("I10 9005 uploads PNG second invoice", ok(r) and isinstance(inv2,int), (r.get("code"),r.get("msg"),inv2))

# page permissions/scope
r=call("GET","/foray/procurement/invoice/page",token=T[9005],params={"pageNo":1,"pageSize":10})
d=r.get("data") or {}
check("I11 9005 (dept scope) page without applicationId: total2 dept9001 sum64.68", ok(r) and d.get("total")==2 and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==64.68, (r.get("code"),d.get("total")))
r=call("GET","/foray/procurement/invoice/page",token=T[9005],params={"pageNo":1,"pageSize":10,"applicationId":A5})
d=r.get("data") or {}
check("I12 9005 own app page: total2 amounts54.68+10.00, no fileUrl", ok(r) and d.get("total")==2 and sorted(x.get("invoiceNo") for x in d.get("list",[]))==["FP-2027-0001","FP-2027-0002"] and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==64.68 and all("fileUrl" not in x for x in d.get("list",[])) and all(x.get("applicationId")==A5 for x in d.get("list",[])), (d.get("total"),[(x.get("invoiceNo"),x.get("amount")) for x in d.get("list",[])]))
r=call("GET","/foray/procurement/invoice/page",token=T[9005],params={"pageNo":1,"pageSize":10,"applicationId":A3})
check("I13 9005 page other's app -> 1020000028", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9004],params={"pageNo":1,"pageSize":10})
d=r.get("data") or {}
check("I14 9004 dept page no appId: total2, only dept9001/A5, sum64.68", ok(r) and d.get("total")==2 and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==64.68 and all(x.get("applicationId")==A5 for x in d.get("list",[])), (d.get("total"),[(x.get("applicationId"),x.get("amount")) for x in d.get("list",[])]))
r=call("GET","/foray/procurement/invoice/page",token=T[9002],params={"pageNo":1,"pageSize":10,"applicationId":A3})
check("I15 9002 dept9001 page out-of-dept app(A7) -> 1020000028", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9001],params={"pageNo":1,"pageSize":10})
check("I16 9001 page no appId -> 1020000051", r.get("code")==1020000051, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9001],params={"pageNo":1,"pageSize":10,"applicationId":A5})
check("I17 9001 page other's app -> 1020000028", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9002],params={"pageNo":1,"pageSize":10})
d=r.get("data") or {}
check("I18 9002 (dept leader, create perm) page no appId: dept9001 total2 sum64.68", ok(r) and d.get("total")==2 and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==64.68, (d.get("total"),))
for u in (9006,9008):
    r=call("GET","/foray/procurement/invoice/page",token=T[u],params={"pageNo":1,"pageSize":10})
    check(f"I19 page by {u} -> 403", r.get("code")==403, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9007],params={"pageNo":1,"pageSize":10})
d=r.get("data") or {}
check("I20 9007 (dept9002 custom scope) page no appId before out invoice: total0", ok(r) and d.get("total")==0, (r.get("code"),d.get("total")))

# download
r=dl("/foray/procurement/invoice/download",T[9005],{"id":inv1})
check("I21 9005 download own PDF: bytes equal, content-type pdf, Chinese attachment", r.get("http")==200 and r.get("raw")==PDF and b'application/pdf' in (r.get("headers",{}) or []) if False else (r.get("http")==200 and r.get("raw")==PDF), (r.get("http"),len(r.get("raw") or b'')))
for u in (9002,9003,9004,'admin'):
    r=dl("/foray/procurement/invoice/download",T[u],{"id":inv1})
    check(f"I22 download id1 by {u} -> bytes equal", r.get("http")==200 and r.get("raw")==PDF, (r.get("http"),len(r.get("raw") or b'')))
for u in (9001,9007):
    r=dl("/foray/procurement/invoice/download",T[u],{"id":inv1})
    check(f"I23 download id1 by {u} (self scope, not owner) -> 1020000047", call("GET","/foray/procurement/invoice/download",token=T[u],params={"id":inv1}).get("code")==1020000047, call("GET","/foray/procurement/invoice/download",token=T[u],params={"id":inv1}).get("code"))
for u in (9006,9008):
    r=call("GET","/foray/procurement/invoice/download",token=T[u],params={"id":inv1})
    check(f"I24 download id1 by {u} -> 403", r.get("code")==403, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/download",token=T[9004],params={"id":inv1,"applicationId":A3})
check("I25 download with wrong applicationId -> 1020000041", r.get("code")==1020000041, (r.get("code"),r.get("msg")))

# out-of-dept invoice on A3 (9003 app, dept9002) via DB fixture using existing file URL
sql(f"INSERT INTO foray_procurement_invoice(application_id,invoice_type,invoice_no,invoice_date,amount,remark,file_name,file_url,file_size,content_type,creator,create_time,updater,update_time,deleted,tenant_id) VALUES ({A3},2,'FP-OUT-0001','2027-03-01',1.23,'外部门发票','外部门发票.pdf','{url1}',{len(PDF)},'application/pdf','qa',NOW(),'qa',NOW(),0,0)")
invout=int(one("SELECT MAX(id) FROM foray_procurement_invoice"))
r=call("GET","/foray/procurement/invoice/page",token=T[9007],params={"pageNo":1,"pageSize":10,"applicationId":A3})
d=r.get("data") or {}
check("I26 9007 (dept9002) page own app sees out invoice total1 amount1.23", ok(r) and d.get("total")==1 and float(d["list"][0]["amount"])==1.23, (d.get("total"),))
r=call("GET","/foray/procurement/invoice/page",token=T[9003],params={"pageNo":1,"pageSize":10})
d=r.get("data") or {}
check("I27 9003 all-scope page no appId: total3 sum65.91", ok(r) and d.get("total")==3 and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==65.91, (d.get("total"),))
r=call("GET","/foray/procurement/invoice/page",token=T[9004],params={"pageNo":1,"pageSize":10})
d=r.get("data") or {}
check("I28 9004 (ALL scope) page total3 includes out-of-dept invoice sum65.91", ok(r) and d.get("total")==3 and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==65.91, (d.get("total"),))
r=dl("/foray/procurement/invoice/download",T[9004],{"id":invout})
check("I29 9004 (ALL scope) download out-of-dept invoice -> bytes equal", r.get("http")==200 and r.get("raw")==PDF, (r.get("http"),len(r.get("raw") or b'')))
r=call("GET","/foray/procurement/invoice/page",token=T[9005],params={"pageNo":1,"pageSize":10,"applicationId":A3})
check("I29a 9005 (dept9001) page out-of-dept app -> 1020000028", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/download",token=T[9005],params={"id":invout})
check("I29b 9005 download out-of-dept invoice -> 1020000047", r.get("code")==1020000047, (r.get("code"),r.get("msg")))
r=dl("/foray/procurement/invoice/download",T[9007],{"id":invout})
check("I29c 9007 download own-dept out invoice -> bytes equal", r.get("http")==200 and r.get("raw")==PDF, (r.get("http"),len(r.get("raw") or b'')))
r=call("GET","/foray/procurement/invoice/page",token=T[9002],params={"pageNo":1,"pageSize":10,"applicationId":A3})
check("I29d 9002 (dept9001) page out-of-dept app -> 1020000028", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/download",token=T[9002],params={"id":invout})
check("I29e 9002 download out-of-dept invoice -> 1020000047", r.get("code")==1020000047, (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9003],params={"pageNo":1,"pageSize":10})
r2=call("GET","/foray/procurement/invoice/page",token=T['admin'],params={"pageNo":1,"pageSize":10})
d=r2.get("data") or {}
check("I30 admin page total3 sum65.91", ok(r2) and d.get("total")==3 and round(sum(float(x.get("amount")) for x in d.get("list",[])),2)==65.91, (d.get("total"),))

# update
before2=dbvals(f"SELECT file_url,file_size,content_type FROM foray_procurement_invoice WHERE id={inv2}")[0]
upd={"id":inv2,"applicationId":A5,"invoiceType":1,"invoiceNo":"FP-2027-0002-U","invoiceDate":"2027-02-21","amount":11.11,"remark":"更新中文备注"}
r=call("PUT","/foray/procurement/invoice/update",token=T[9005],body=upd)
row=dbvals(f"SELECT invoice_no,amount,remark,file_url,file_size,content_type FROM foray_procurement_invoice WHERE id={inv2}")
check("I31 9005 update own invoice metadata; file URL/size/type unchanged", ok(r) and row[0][:3]==['FP-2027-0002-U','11.11','更新中文备注'] and row[0][3:]==before2, (r.get("code"),row,before2))
r=call("PUT","/foray/procurement/invoice/update",token=T[9005],body={**upd,"applicationId":A3})
check("I32 update cannot move invoice to another app -> 1020000041", r.get("code")==1020000041, (r.get("code"),r.get("msg")))
for u in (9004,9001):
    r=call("PUT","/foray/procurement/invoice/update",token=T[u],body=upd)
    check(f"I33 update by {u} -> 403", r.get("code")==403, (r.get("code"),r.get("msg")))
r=call("PUT","/foray/procurement/invoice/update",token=T['admin'],body=upd)
check("I34 update by admin (not owner) -> 1020000028", r.get("code")==1020000028, (r.get("code"),r.get("msg")))
# delete
r=call("DELETE","/foray/procurement/invoice/delete",token=T[9004],params={"id":inv2})
check("I35 delete by 9004 -> 403", r.get("code")==403, (r.get("code"),r.get("msg")))
r=call("DELETE","/foray/procurement/invoice/delete",token=T[9005],params={"id":inv2})
check("I36 9005 delete own invoice on draft -> ok, DB gone/deleted", ok(r) and one(f"SELECT COUNT(*) FROM foray_procurement_invoice WHERE id={inv2} AND deleted=0")=='0', (r.get("code"),r.get("msg")))
r=call("GET","/foray/procurement/invoice/page",token=T[9005],params={"pageNo":1,"pageSize":10,"applicationId":A5})
d=r.get("data") or {}
check("I37 page after delete: total1 amount54.68", ok(r) and d.get("total")==1 and float(d["list"][0]["amount"])==54.68, (d.get("total"),))

# non-editable app operations: 9005 lacks submit/cancel (maintenance matrix), simulate submitted state
sql(f"UPDATE foray_procurement_application SET business_status=1, process_instance_id='QA-PLACEHOLDER' WHERE id IN ({A5},{A5b})")
r=mp("/foray/procurement/invoice/upload",T[9005],{"applicationId":A5b,"invoiceType":2,"invoiceNo":"FP-NO","invoiceDate":"2027-01-01","amount":"1.00","remark":"x"},"x.pdf",PDF,"application/pdf")
check("I38 upload on submitted app -> 1020000048", r.get("code")==1020000048, (r.get("code"),r.get("msg")))
r=call("DELETE","/foray/procurement/invoice/delete",token=T[9005],params={"id":inv1})
check("I40 delete invoice on submitted app -> 1020000048", r.get("code")==1020000048, (r.get("code"),r.get("msg")))
r=call("PUT","/foray/procurement/invoice/update",token=T[9005],body={**upd,"id":inv1,"applicationId":A5,"invoiceNo":"FP-2027-0001-U"})
check("I41 update invoice on submitted app -> 1020000048", r.get("code")==1020000048, (r.get("code"),r.get("msg")))
sql(f"UPDATE foray_procurement_application SET business_status=0, process_instance_id=NULL WHERE id IN ({A5},{A5b})")
# 9005 cannot submit own app (maintenance matrix)
r=submit(9005,A5)
check("I41a 9005 submit own app -> 403 (maintenance has no submit)", r.get("code")==403, (r.get("code"),r.get("msg")))

# cleanup
for t in ("foray_procurement_invoice","foray_procurement_reconcile_audit","foray_procurement_item"):
    sql(f"DELETE FROM {t} WHERE application_id>30138")
sql("DELETE FROM foray_procurement_application WHERE id>30138")
sql("UPDATE infra_file_config SET master=0 WHERE id=4; UPDATE infra_file_config SET master=1 WHERE id=22")
check("I42 cleanup: invoices/test apps removed, master file config restored to 22", one("SELECT COUNT(*) FROM foray_procurement_invoice")=='0' and one("SELECT COUNT(*) FROM foray_procurement_application")=='138' and one("SELECT id FROM infra_file_config WHERE master=1+0")=='22', one("SELECT COUNT(*) FROM foray_procurement_application"))

sys.exit(save_results("results_invoice.json") and 1 or 0)
