#!/usr/bin/env python3
"""t5 fixture generator: roles/users/depts, 1000 schedule history + boundary rows, 138 procurement rows.
Writes fixtures.sql (SQL) into same dir. Synthetic data only; empty/temporary DB.
"""
import os, sys
from datetime import datetime, time as dtime, timedelta
from decimal import Decimal, ROUND_HALF_UP

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lib import W, F, F2, HIST_BASE, SEASON, EVIDENCE, DB_NAME, ds, dstr

OUT = []
def w(s): OUT.append(s)
def at(n, t="00:00:00"):
    return ds(W + timedelta(days=n), t)

PW = '$2a$04$.vd8nPeLwxt6hnSzmAoAyul8BOLX7Cib6QhcxRe30rfvrIPQHH1OG'  # admin123
w("SET NAMES utf8mb4; USE `%s`;" % DB_NAME)
w("-- ===== QA roles/users/depts (ids 9000+) =====")
w("DELETE FROM system_role_menu WHERE role_id BETWEEN 9001 AND 9099;")
w("DELETE FROM system_user_role WHERE user_id BETWEEN 9001 AND 9099;")
w("DELETE FROM system_users WHERE id BETWEEN 9001 AND 9099;")
w("DELETE FROM system_role WHERE id BETWEEN 9001 AND 9099;")
w("DELETE FROM system_dept WHERE id BETWEEN 9001 AND 9099;")
w("INSERT INTO system_dept(id,name,parent_id,sort,leader_user_id,status,creator,tenant_id) VALUES")
w(" (9001,'QA一部',0,1,9002,0,'qa',1),(9002,'QA二部',0,2,9008,0,'qa',1),(9003,'QA财务部',0,3,NULL,0,'qa',1),")
w(" (9004,'QA三部',9002,4,NULL,0,'qa',1);")
w("INSERT INTO system_users(id,username,password,nickname,dept_id,mobile,status,creator,tenant_id) VALUES")
users = {
 9001:('qa9001','QA本人',9001),
 9002:('qa9002','QA本组',9001),
 9003:('qa9003','QA全队',9001),
 9004:('qa9004','QA财务',9002),
 9005:('qa9005','QA维护',9001),
 9006:('qa9006','QA对账',9001),
 9007:('qa9007','QA二部申请人',9002),
 9008:('qa9008','QA二部负责人',9002),
 9009:('qa9009','QA三部申请人',9004),
 9010:('qa9010','QA组织管理员',9001),
 9011:('qa9011','QA二部组织管理员',9002),
 9012:('qa9012','QA二部成员',9002),
 9013:('qa9013','QA待入队成员',9001),
}
rows=[]
for uid,(un,nick,dept) in users.items():
    status = 1 if uid == 9013 else 0
    rows.append(f"({uid},'{un}','{PW}','{nick}',{dept},'1380000{uid}',{status},'qa',1)")
w(",".join(rows)+";")
# 9001 恢复 data_scope=5 (SELF)，与真实申请人一致：无 query 权限时采购读收窄为本人（60）；
# 负责人解析已由采购审批内部忽略数据权限完成（t46），不再依赖「看得见本部门」，
# 因此 9001 用 SELF 也能创建/提交，回归真实身份而不是为缺陷绕行。
# 9007 保留 data_scope=2 (DEPT_CUSTOM + 空 custom ids → 补 userDeptId = 本人部门 二部)，
# 是正常部门申请人身份，读范围=二部（38）；不是 SELF。
# 9009 用 data_scope=3 (DEPT，本部门范围) 放在 dept 9004：该部门 leader_user_id 为空，
# 父部门 9002 负责人 9008 → 覆盖「本部门无负责人时上级审批」独立回归（t47）。
# OA-09：9001 以申请人身份登记实付并关闭本人单。9012/9013 也复用 qa_self，
# 因此仅给用户 9001 追加 SELF 登记角色；维护员 9005 不持已废弃的 25708，也不授予资金权限。
roles = {
 9001:('qa_self','QA本人',5,[25703,25704,25706,25707,25709,2402,2404,3040,3011]),
 9002:('qa_dept','QA本组',3,[25702,25703,25704,25706,25707,179,180,2402,2404,3040,3010,3011]),
 9003:('qa_all','QA全队',1,[25702,25703,25704,2402,2404,3040]),
 9004:('qa_finance','QA财务',1,[25702,25720,25723]),
 9005:('qa_maint','QA维护',3,[25700,25701,25702,25703,25704,25705,25720,25721,25722,25723,2402,3040]),
 9006:('qa_recon','QA对账',1,[25702,25710,179]),
 9007:('qa_app2','QA二部申请人',2,[25702,25703,25704,25706,25707,3040,2402]),
 9008:('qa_mgr2','QA二部负责人',3,[25702,25704,179,180,2402]),
 9009:('qa_app3','QA三部申请人',3,[25702,25703,25704,25706,25707,3011]),
 9010:('qa_org_all','QA组织管理员',1,[2407]),
 9011:('qa_org_dept','QA二部组织管理员',3,[2407]),
 9014:('qa_register_self','QA本人采购登记',5,[25730]),
}
w("INSERT INTO system_role(id,name,code,sort,data_scope,data_scope_dept_ids,status,type,creator,tenant_id) VALUES")
w(",".join(f"({rid},'{r[1]}','{r[0]}',1,{r[2]},'',0,2,'qa',1)" for rid,r in roles.items())+";")
w("INSERT INTO system_user_role(id,user_id,role_id,creator,tenant_id) VALUES")
user_role = {9012: 9001, 9013: 9001}
w(",".join(f"({uid},{uid},{user_role.get(uid, uid)},'qa',1)" for uid in users)+";")
w("INSERT INTO system_user_role(user_id,role_id,creator,tenant_id) VALUES (9001,9014,'qa',1);")
# OA-09: only task-query roles get the two additional personal boxes.
w("INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) SELECT r.id,m.id,'qa',1 FROM system_role r CROSS JOIN system_menu m WHERE r.id IN (9002,9006) AND m.deleted=0 AND m.permission IN ('bpm:process-instance:query','bpm:process-instance-cc:query') AND m.id NOT IN (179,180);")
rm=[]
for rid,r in roles.items():
    for mid in r[3]:
        rm.append(f"({rid},{mid})")
w("INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) VALUES " + ",".join(f"({rid},{mid},'qa',1)" for rid,mid in [(int(x[1:].split(',')[0]),int(x.split(',')[1][:-1])) for x in rm]) + ";")
# 菜单祖先闭包：后端 filterDisableMenus 要求父菜单也在角色菜单集合内，否则按钮权限会被过滤成空。
# 对所有 QA 角色（9001-9099）按 system_menu.parent_id 递归补齐到根；只补 QA 夹具数据，不放宽任何权限。
w("INSERT INTO system_role_menu(role_id,menu_id,creator,tenant_id) WITH RECURSIVE qa_menu_ancestors(role_id,menu_id) AS ("
  "SELECT rm.role_id,m.parent_id FROM system_role_menu rm JOIN system_menu m ON m.id=rm.menu_id "
  "WHERE rm.role_id BETWEEN 9001 AND 9099 AND rm.deleted=b'0' AND m.parent_id IS NOT NULL AND m.parent_id<>0 "
  "UNION ALL "
  "SELECT a.role_id,m.parent_id FROM qa_menu_ancestors a JOIN system_menu m ON m.id=a.menu_id "
  "WHERE m.parent_id IS NOT NULL AND m.parent_id<>0) "
  "SELECT DISTINCT a.role_id,a.menu_id,'qa',1 FROM qa_menu_ancestors a "
  "JOIN system_menu m ON m.id=a.menu_id AND m.deleted=b'0' "
  "WHERE NOT EXISTS (SELECT 1 FROM system_role_menu x WHERE x.role_id=a.role_id AND x.menu_id=a.menu_id AND x.deleted=b'0');")

# ===== schedules =====
w("-- ===== schedules: 1000 history + participant + boundaries =====")
w("DELETE FROM foray_schedule_reminder;")
w("DELETE FROM foray_schedule_participant WHERE schedule_id > 22999;")
w("DELETE FROM foray_schedule WHERE id > 22999;")
w("DELETE FROM foray_schedule_reminder WHERE schedule_id BETWEEN 20001 AND 22999;")
w("DELETE FROM foray_schedule_participant WHERE schedule_id BETWEEN 20001 AND 22999;")
w("DELETE FROM foray_schedule WHERE id BETWEEN 20001 AND 22999;")

def sched_row(sid, typ, name, start, end, status=1, owner=9001, prec=2, deleted=0, allday=0, tenant=1):
    return (f"({sid},{typ},'{name}','QA历史日程 {sid}',NULL,'{start}','{end}',{allday},{prec},{status},'3',{owner},0,'qa','{start}','qa','{start}',{deleted},{tenant})")

cols = ("INSERT INTO foray_schedule(id,type,name,description,project_id,start_time,end_time,all_day,`precision`,status,priority,owner_user_id,sort,creator,create_time,updater,update_time,deleted,tenant_id) VALUES\n")
rows=[]
# 1000 historical rows, spread from HIST_BASE to ~W-70, owner 9001
base = datetime.combine(HIST_BASE, dtime(8, 0, 0))
for i in range(1000):
    d = base + timedelta(days=i*0.65)
    st = d.replace(hour=8 + (i % 10), minute=(i*7) % 60, second=(i*13) % 60)
    # ensure deterministic timestamp string
    dur = 30 + (i % 5)*30  # minutes
    en = st + timedelta(minutes=dur)
    typ = 1 if i % 7 == 0 else 2
    rows.append(sched_row(20001+i, typ, f"历史日程-{i:04d}", st.strftime('%Y-%m-%d %H:%M:%S'), en.strftime('%Y-%m-%d %H:%M:%S')))
w(cols + ",\n".join(rows) + ";")

# participants for first 60 history rows: add user 9002 as participant (tests participant visibility)
w("INSERT INTO foray_schedule_participant(schedule_id,user_id,role,primary_owner,user_key,creator,tenant_id) VALUES")
w(",".join(f"({20001+i},9002,2,0,'{20001+i}_9002','qa',1)" for i in range(60)) + ";")

# 40 schedules in future month F owned by 9007 with 9001 participant role 2
rows=[]
for i in range(40):
    st = datetime.combine(F, dtime(9, 0, 0))+timedelta(days=i//2, hours=i%2*2)
    en = st+timedelta(minutes=45)
    rows.append(sched_row(21001+i, 2, f"参与日程-{i:02d}", st.strftime('%Y-%m-%d %H:%M:%S'), en.strftime('%Y-%m-%d %H:%M:%S'), owner=9007))
w(cols + ",\n".join(rows) + ";")
w("INSERT INTO foray_schedule_participant(schedule_id,user_id,role,primary_owner,user_key,creator,tenant_id) VALUES")
w(",".join(f"({21001+i},9001,2,0,'{21001+i}_9001','qa',1)" for i in range(40)) + ";")
# 10 schedules owned 9007 no participant (privacy)
rows=[]
for i in range(10):
    st = datetime.combine(F2, dtime(9, 0, 0))+timedelta(days=i)
    en = st+timedelta(minutes=45)
    rows.append(sched_row(21101+i, 2, f"二部私有-{i:02d}", st.strftime('%Y-%m-%d %H:%M:%S'), en.strftime('%Y-%m-%d %H:%M:%S'), owner=9007))
w(cols + ",\n".join(rows) + ";")

# boundary rows current week W (Mon) .. W+7 (Mon)
def b(sid, start, end, **kw):
    return sched_row(sid, 2, f"边界-{sid}", start+':00' if len(start)==16 else start, end+':00' if len(end)==16 else end, **kw)
rows=[]
rows.append(b(22001, at(-1,'23:00:00'), at(0)))
rows.append(b(22002, at(7), at(7,'01:00:00')))
rows.append(b(22003, at(0), at(0,'01:00:00')))
rows.append(b(22004, at(4,'10:00:00'), at(4,'12:00:00')))
rows.append(sched_row(22005,2,'边界-全天',at(2),at(2,'23:59:59'),allday=1))
rows.append(b(22006, at(-4), at(11)))
rows.append(b(22007, at(6,'15:00:00'), at(6,'15:00:00')))
rows.append(b(22008, at(3,'10:00:00'), at(3,'12:00:00'),status=2))
rows.append(b(22009, at(5,'09:00:00'), at(5,'10:00:00'),owner=9007))
rows.append(b(22010, at(5,'11:00:00'), at(5,'12:00:00'),owner=9007))
rows.append(b(22011, at(5,'13:00:00'), at(5,'14:00:00'),deleted=1))
rows.append(b(22012, at(5,'15:00:00'), at(5,'16:00:00'),owner=9007))
rows.append(b(22013, at(6,'23:59:59'), at(6,'23:59:59')))
rows.append(b(22014, at(7,'00:00:00'), at(7,'00:01:00')))
rows.append(b(22015, at(-1,'23:59:00'), at(0)))
rows.append(b(22016, at(1,'10:00:00'), at(1,'11:00:00'),owner=9007))
rows.append(b(22017, at(1,'12:00:00'), at(1,'13:00:00'),owner=9007))
rows.append(b(22018, at(1,'14:00:00'), at(1,'15:00:00'),status=0))
rows.append(b(22019, at(2,'09:00:00'), at(2,'10:00:00')))
rows.append(b(22020, at(3,'09:00:00'), at(3,'10:00:00'),tenant=1))
w(cols + ",\n".join(rows) + ";")
w("INSERT INTO foray_schedule_participant(schedule_id,user_id,role,primary_owner,user_key,creator,tenant_id) VALUES")
parts=[]
for sid in (22009,):
    parts.append(f"({sid},9001,2,0,'{sid}_9001','qa',1)")
parts.append("(22010,9001,0,0,'22010_9001','qa',1)")
parts.append("(22017,9001,2,0,'22017_9001','qa',1)")
parts.append("(22019,9001,2,0,'22019_9001','qa',1)")
parts.append("(22020,9001,2,0,'22020_9001','qa',1)")
w(",".join(parts)+";")
# 22017 participant soft-deleted: mark deleted=1 after insert
w("UPDATE foray_schedule_participant SET deleted=1 WHERE schedule_id=22017;")

# ===== procurement 138 =====
w("-- ===== procurement 138 mixed =====")
w("DELETE FROM foray_procurement_invoice WHERE application_id > 30138;")
w("DELETE FROM foray_procurement_reconcile_audit;")
w("DELETE FROM foray_procurement_item WHERE application_id > 30138;")
w("DELETE FROM foray_procurement_application WHERE id > 30138;")
w("DELETE FROM foray_procurement_application WHERE id BETWEEN 30001 AND 30999;")
w("DELETE FROM foray_procurement_item WHERE application_id BETWEEN 30001 AND 30999;")
app_rows=[]; item_rows=[]
status_names={0:'草稿',1:'已提交',2:'审批中',3:'已审批',4:'已驳回',5:'已取消',6:'已采购',7:'已关闭'}
for i in range(138):
    aid=30001+i
    status=i%8
    if i<60: uid,dept,leader=9001,9001,9002
    elif i<80: uid,dept,leader=9002,9001,9002
    elif i<100: uid,dept,leader=9003,9001,9002
    else: uid,dept,leader=9007,9002,9008
    appno=f"2027-BZJ-{i+1:04d}"
    season=(SEASON+'赛季') if i%3 else '2026遗留'
    cat=['标准件','非标件','办公耗材'][i%3]
    # two items with exact 2-dec amounts
    q1=Decimal((i%5)+1); p1=(Decimal((i*37)%20000)+Decimal(100))/Decimal(100)
    a1=(q1*p1).quantize(Decimal('0.01'))
    q2=Decimal(1) if i%2==0 else Decimal(2); p2=(Decimal((i*11)%700)+Decimal(50))/Decimal(100)
    a2=(q2*p2).quantize(Decimal('0.01'))
    total=(a1+a2).quantize(Decimal('0.01'))
    ct=(datetime.combine(W - timedelta(days=18), dtime(0,0,0))+timedelta(days=i//5, hours=i%5)).strftime('%Y-%m-%d %H:%M:%S')
    app_rows.append(f"({aid},'{appno}','{season}','{cat}','中文备注：{status_names[status]}申请，含中文物料与金额 ¥{total}',{total},{status},{uid},{dept},{leader},NULL,NULL,'qa','{ct}','qa','{ct}',0,1)")
    item_rows.append(f"({aid},'中文物资-{i:04d}-螺钉','规格 M6×20 中文','个',{q1},'{p1}',{a1},'明细一',1,'qa','{ct}','qa','{ct}',0,1)")
    item_rows.append(f"({aid},'中文物资-{i:04d}-垫片','规格 6mm 中文','片',{q2},'{p2}',{a2},'明细二',2,'qa','{ct}','qa','{ct}',0,1)")
w("INSERT INTO foray_procurement_application(id,application_no,season,category1,remark,total_amount,business_status,start_user_id,dept_id,dept_leader_user_id,process_instance_id,reason,creator,create_time,updater,update_time,deleted,tenant_id) VALUES")
w(",\n".join(app_rows)+";")
w("INSERT INTO foray_procurement_item(application_id,material_name,spec,unit,quantity,unit_price,amount,remark,sort,creator,create_time,updater,update_time,deleted,tenant_id) VALUES")
w(",\n".join(item_rows)+";")
w(f"DELETE FROM foray_procurement_code_seq WHERE season='{SEASON}' AND cat_abbr='BZJ';")
w(f"INSERT INTO foray_procurement_code_seq(season,cat_abbr,current_seq,creator,create_time,tenant_id) VALUES ('{SEASON}','BZJ',138,'qa',NOW(),0);")

# ===== attendance fixtures =====
w("-- ===== attendance punches/leaves for 9003 =====")
w("DELETE FROM foray_attendance_punch WHERE id BETWEEN 40001 AND 40200;")
w("DELETE FROM foray_attendance_leave WHERE id BETWEEN 41001 AND 41100;")
w("DELETE FROM foray_attendance_day_row WHERE id BETWEEN 43001 AND 43100;")
w("DELETE FROM foray_attendance_weekly_summary WHERE id BETWEEN 42001 AND 42100;")
w("DELETE FROM foray_attendance_rule_target WHERE target_id BETWEEN 9001 AND 9099;")
w("DELETE FROM foray_attendance_settlement_log;")
# week W: Mon-Fri punches for 9003, in 09:00 out 18:00 => 9h/day, 5 days = 2700 min (45h) > 1800
rows=[]
pid=40001
for d in range(5):
    day=(datetime.combine(W, dtime(0,0,0))+timedelta(days=d))
    rows.append(f"({pid},9003,'{day.strftime('%Y-%m-%d')} 09:00:00',1,1,NULL,'qa-req-{pid}',NULL,NULL,0,'qa','{day.strftime('%Y-%m-%d')} 09:00:00','qa','{day.strftime('%Y-%m-%d')} 09:00:00',0,1)"); pid+=1
    rows.append(f"({pid},9003,'{day.strftime('%Y-%m-%d')} 18:00:00',2,1,NULL,'qa-req-{pid}',NULL,NULL,0,'qa','{day.strftime('%Y-%m-%d')} 18:00:00','qa','{day.strftime('%Y-%m-%d')} 18:00:00',0,1)"); pid+=1
# previous week W-7 for NORMAL settle: 3 days 8h = 1440 min (<1800, met=false)
for d in range(3):
    day=(datetime.combine(W - timedelta(days=7), dtime(0,0,0))+timedelta(days=d))
    rows.append(f"({pid},9003,'{day.strftime('%Y-%m-%d')} 09:00:00',1,1,NULL,'qa-req-{pid}',NULL,NULL,0,'qa','{day.strftime('%Y-%m-%d')} 09:00:00','qa','{day.strftime('%Y-%m-%d')} 09:00:00',0,1)"); pid+=1
    rows.append(f"({pid},9003,'{day.strftime('%Y-%m-%d')} 17:00:00',2,1,NULL,'qa-req-{pid}',NULL,NULL,0,'qa','{day.strftime('%Y-%m-%d')} 17:00:00','qa','{day.strftime('%Y-%m-%d')} 17:00:00',0,1)"); pid+=1
w("INSERT INTO foray_attendance_punch(id,user_id,punch_time,punch_type,source,device_id,client_request_id,corrected_from_id,correction_note,status,creator,create_time,updater,update_time,deleted,tenant_id) VALUES")
w(",\n".join(rows)+";")
# leave 9003 on W+2 (Wednesday current week), one full day
# 3 baseline weekly summaries (old week, unrelated users) so attendance regression's
# max-id baseline is deterministic: 3 summaries and 21 day rows.
base_week = W - timedelta(days=70)
sum_rows=[]; day_rows=[]
for k,uid in enumerate((9004, 9005, 9006)):
    sid=42001+k
    sum_rows.append(f"({sid},{uid},'{dstr(base_week)}','{dstr(base_week+timedelta(days=6))}',1,0,1800,1800,0,0.0000,0,0,0,0,0,'qa-baseline-{sid}',1,'qa',NOW(),'qa',NOW(),0,1)")
    for dd in range(7):
        day_rows.append(f"({43001+k*7+dd},{sid},{uid},'{dstr(base_week+timedelta(days=dd))}',0.0000,0,0,NULL,NULL,'qa',NOW(),'qa',NOW(),0,1)")
w("INSERT INTO foray_attendance_weekly_summary(id,user_id,week_start_date,week_end_date,calculation_version,rule_id,required_minutes_per_week,base_required_minutes_per_week,worked_minutes,worked_hours,anomaly_minutes,anomaly_days,leave_days,on_leave,met_required,punch_fingerprint,settlement_source,creator,create_time,updater,update_time,deleted,tenant_id) VALUES")
w(",".join(sum_rows)+";")
w("INSERT INTO foray_attendance_day_row(id,summary_id,user_id,work_date,worked_hours,worked_seconds,anomaly_sessions,first_check_in_at,last_check_out_at,creator,create_time,updater,update_time,deleted,tenant_id) VALUES")
w(",".join(day_rows)+";")
w("INSERT INTO foray_attendance_leave(id,user_id,leave_date,leave_kind,reason,creator,create_time,updater,update_time,deleted,tenant_id) VALUES")
w(f"(41001,9003,'{dstr(W + timedelta(days=2))}',1,'QA中文事假', 'qa','{ds(W - timedelta(days=4), '10:00:00')}','qa','{ds(W - timedelta(days=4), '10:00:00')}',0,1);")

out = os.path.join(EVIDENCE, "fixtures.sql")
with open(out,'w',encoding='utf-8') as f:
    f.write("\n".join(OUT)+"\n")
print("wrote", out)
