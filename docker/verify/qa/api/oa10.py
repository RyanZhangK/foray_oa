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
