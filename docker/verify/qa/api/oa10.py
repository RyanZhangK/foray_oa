"""Important announcement lifecycle; browser handles first read and confirmation."""
import sys
from pathlib import Path
from multipart_qa import mp
from lib import one, EVIDENCE, call, check, ok, save_results, tok

ROOT = '/system/notice/'
state = Path(EVIDENCE) / '.oa10-id'
phase = sys.argv[1]
admin, member = tok(1), tok(9001)
page = dict(pageNo=1, pageSize=100)


def get(uid, nid):
    return call('GET', ROOT + 'my-get', tok(uid), params={'id': nid})


def create(**kwargs):
    body = dict(title='QA-OA10', content='QA-OA10', type=2, status=0, important=True, pinned=True, fileIds=[])
    body.update(kwargs)
    r = call('POST', ROOT + 'create', admin, body=body)
    check('管理员创建公告', ok(r), r.get('code'))
    return int(r['data'])


if phase == 'before':
    hidden = [create(status=1), create(publishAt='2099-01-01 00:00:00')]
    payload = b'%PDF-1.4\nQA-OA10\n%%EOF'
    upload = mp(ROOT + 'upload', admin, {}, 'qa.pdf', payload, 'application/pdf')
    check('受控附件上传', ok(upload), upload.get('code'))
    fid = upload['data']['id']
    nid = create(fileIds=[fid])
    for item in (nid, hidden[0]):
        file = call('GET', ROOT + 'download', member, params=dict(noticeId=item, fileId=fid), raw=True)
        check('附件只允许绑定且可见的公告下载', (file['raw'] == payload) if item == nid else file['raw'] != payload and file['http'] > 0, file['http'])
    state.write_text(str(nid))
    for uid in (1, 9001, 9002, 9004, 9005):
        r = call('GET', ROOT + 'my-page', tok(uid), params=page)
        ids = [x['id'] for x in r['data']['list']]
        check(f'用户{uid} 置顶发布可见，列表排除草稿及未来', ids[:1] == [nid] and set(ids).isdisjoint(hidden))
    for item in hidden:
        r = get(9001, item)
        check('猜未发布公告 ID 无正文', r.get('code') not in (None, 0, -1, -2) and not r.get('data'), r.get('code'))
    # F3: update ONLY pinned, omitting publishAt/important: a future publish time must be preserved.
    f3 = create(title='QA-OA10-F3未来', publishAt='2099-01-01 00:00:00')
    r = call('PUT', ROOT + 'update', admin, body=dict(
        id=f3, title='QA-OA10-F3未来', content='QA-OA10-F3', type=2, status=0,
        pinned=False, fileIds=[]))
    f3row = one(f"SELECT CONCAT(COALESCE(DATE_FORMAT(p.publish_at,'%Y-%m-%d %H:%i:%s'),'NULL'),'|',p.important+0,'|',p.pinned+0) "
                f"FROM oa_notice_policy p WHERE p.tenant_id=1 AND p.notice_id={f3}")
    check('OA10 F3 仅改置顶且省略 publishAt 时保留未来发布时间与 important', ok(r) and f3row == '2099-01-01 00:00:00|1|0', (r.get('code'), f3row))
    f3ev = one(f"SELECT CONCAT(COALESCE(DATE_FORMAT(next_retry_at,'%Y-%m-%d %H:%i:%s'),'NULL'),'|',status) "
               f"FROM foray_notify_event WHERE tenant_id=1 AND event_key='notice-publish:{f3}' AND user_id=1")
    check('OA10 F3 省略 publishAt 不改写未来事件 next_retry_at', ok(r) and f3ev == '2099-01-01 00:00:00|PENDING', f3ev)
    r = call('PUT', ROOT + 'update', admin, body=dict(
        id=f3, title='QA-OA10-F3未来', content='QA-OA10-F3', type=2, status=0,
        pinned=False, publishAt='2099-02-01 00:00:00', fileIds=[]))
    f3ev2 = one(f"SELECT CONCAT(COALESCE(DATE_FORMAT(next_retry_at,'%Y-%m-%d %H:%i:%s'),'NULL'),'|',status) "
                f"FROM foray_notify_event WHERE tenant_id=1 AND event_key='notice-publish:{f3}' AND user_id=1")
    check('OA10 F3 改期同步 PENDING 事件 next_retry_at', ok(r) and f3ev2 == '2099-02-01 00:00:00|PENDING', (r.get('code'), f3ev2))
    r = call('GET', ROOT + 'my-page', member, params=page)
    f3ids = [x['id'] for x in r['data']['list']]
    check('OA10 F3 仅改置顶后未来公告仍不提前可见', ok(r) and f3 not in f3ids, (r.get('code'), f3, f3ids[:5]))
    # F3: explicit JSON null must clear publishAt (different from the omitted field), making it visible now.
    r = call('PUT', ROOT + 'update', admin, body=dict(
        id=f3, title='QA-OA10-F3未来', content='QA-OA10-F3', type=2, status=0,
        pinned=False, publishAt=None, fileIds=[]))
    f3cleared = one(f"SELECT publish_at IS NULL FROM oa_notice_policy WHERE tenant_id=1 AND notice_id={f3}")
    f3ev3 = one(f"SELECT CASE WHEN next_retry_at IS NULL OR status='SENT' THEN 1 ELSE 0 END "
                f"FROM foray_notify_event WHERE tenant_id=1 AND event_key='notice-publish:{f3}' AND user_id=1")
    r2 = call('GET', ROOT + 'my-page', member, params=page)
    f3ids2 = [x['id'] for x in r2['data']['list']]
    check('OA10 F3 显式 null publishAt 才清空并即时可见', ok(r) and f3cleared == '1' and ok(r2) and f3 in f3ids2, (r.get('code'), f3cleared, f3ids2[:5]))
    check('OA10 F3 清空 publishAt 释放未投递事件等待', ok(r) and f3ev3 == '1', f3ev3)
    r = call('POST', ROOT + 'archive', admin, body=dict(id=f3))
    check('OA10 F3 清理已显式发布的测试公告', ok(r), r.get('code'))
    r = get(9001, nid)
    check('详情不等于已确认', ok(r) and r['data']['confirmed'] is False)
else:
    nid = int(state.read_text())
    r = get(9001, nid)
    check('浏览器显式确认已持久化', ok(r) and r['data']['read'] and r['data']['confirmed'])
    r = call('POST', ROOT + 'confirm', member, body={'id': nid})
    check('重复确认幂等', ok(r), r.get('code'))
    for uid in (9001, 9004, 9005):
        r = call('GET', ROOT + 'receipt-page', tok(uid), params=dict(page, noticeId=nid))
        check(f'qa{uid} 禁止实名统计', r.get('code') == 403, r.get('code'))
    r = call('GET', ROOT + 'receipt-page', admin, params=dict(page, noticeId=nid))
    rows = [x for x in r['data']['list'] if x['userId'] == 9001]
    check('实名统计本人唯一且有两个时间戳', len(rows) == 1 and rows[0]['readTime'] and rows[0]['confirmTime'])
    check('DB 确认记录唯一', one(f'SELECT COUNT(*) FROM oa_notice_receipt WHERE tenant_id=1 AND user_id=9001 AND notice_id={nid} AND confirm_time IS NOT NULL') == '1')
    r = call('POST', ROOT + 'archive', admin, body={'id': nid})
    check('归档后详情不可见', ok(r) and not get(9001, nid).get('data'))
    r = call('GET', ROOT + 'receipt-page', admin, params=dict(page, noticeId=nid))
    check('归档保留回执', ok(r) and rows and rows[0] in r['data']['list'])
sys.exit(bool(save_results(f'results_oa10_{phase}.json')))
