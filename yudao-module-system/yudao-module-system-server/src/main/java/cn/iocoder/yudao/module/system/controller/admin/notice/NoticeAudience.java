package cn.iocoder.yudao.module.system.controller.admin.notice;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.service.SecurityFrameworkService;
import cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver;
import cn.iocoder.yudao.module.system.controller.admin.notice.vo.NoticeRespVO;
import cn.iocoder.yudao.module.system.controller.admin.notice.vo.NoticeSaveReqVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.jdbc.core.BeanPropertyRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.enums.GlobalErrorCodeConstants.*;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;
import static cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils.getLoginUserId;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;

@RestController
@RequestMapping("/system/notice")
@RequiredArgsConstructor
public class NoticeAudience {
    private final JdbcTemplate db;
    private final SecurityFrameworkService permission;
    private static final String FROM = """
            FROM system_notice n LEFT JOIN oa_notice_policy p ON p.tenant_id=n.tenant_id AND p.notice_id=n.id
            LEFT JOIN oa_notice_receipt r ON r.tenant_id=n.tenant_id AND r.notice_id=n.id AND r.user_id=?
            WHERE n.tenant_id=? AND n.deleted=0
            """;
    private static final String VISIBLE = " AND n.status=0 AND COALESCE(p.archived,0)=0 AND (p.publish_at IS NULL OR p.publish_at<=?) ";
    private static final String SELECT = """
            SELECT n.id,n.title,n.type,n.create_time,n.status,COALESCE(p.important,0) important,
            COALESCE(p.pinned,0) pinned,COALESCE(p.archived,0) archived,p.publish_at,
            (r.read_time IS NOT NULL) AS `read`,(r.confirm_time IS NOT NULL) confirmed,
            (n.creator=?) can_view_receipts
            """;
    private static final BeanPropertyRowMapper<NoticeRespVO> ROW = new BeanPropertyRowMapper<>(NoticeRespVO.class);

    private long tenant() { return ForayTenantResolver.resolve(); }
    private LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")); }
    private int offset(PageParam page) { return Math.multiplyExact(page.getPageNo()-1, page.getPageSize()); }

    void requireActive() {
        if (getLoginUserId() == null || db.queryForObject("SELECT COUNT(*) FROM system_users WHERE tenant_id=? AND id=? AND status=0 AND deleted=0",
                Long.class, tenant(), getLoginUserId()) != 1) throw exception(FORBIDDEN);
    }

    void save(Long id, NoticeSaveReqVO request) {
        // 单组织模式关闭租户拦截器时，平台 system_notice 的 insert 不带 tenant_id（落库为默认 0）；
        // 统一归一到当前解析租户，保证策略、回执与发布事件按同一租户读写。
        db.update("UPDATE system_notice SET tenant_id=? WHERE id=? AND tenant_id=0", tenant(), id);
        // publishAt 三态：未提供（保留原定时）/ 显式 null（清空）/ 非空（设置）。
        // 仅当请求显式携带 publishAt 时才改写该列，避免只改 important/pinned 时清空未来公告的定时。
        db.update("""
                INSERT INTO oa_notice_policy (tenant_id,notice_id,important,pinned,publish_at) VALUES(?,?,COALESCE(?,0),COALESCE(?,0),?)
                ON DUPLICATE KEY UPDATE important=COALESCE(?,important),pinned=COALESCE(?,pinned),publish_at=IF(?,VALUES(publish_at),publish_at)
                """, tenant(), id, request.getImportant(), request.getPinned(), request.getPublishAt(), request.getImportant(),
                request.getPinned(), request.isPublishAtProvided());
        if (request.isPublishAtProvided()) {
            // 定时改期/清空后同步未投递事件；SENT/DEAD/PROCESSING 与重试次数保持不变。
            db.update("UPDATE foray_notify_event SET next_retry_at=?, update_time=?"
                            + " WHERE tenant_id=? AND deleted=false AND business_type='NOTICE' AND business_id=? AND status IN ('PENDING','FAILED')",
                    request.getPublishAt(), now(), tenant(), String.valueOf(id));
        }
        List<Long> files = request.getFileIds();
        if (files == null) return;
        if (files.size()>10 || files.contains(null) || new HashSet<>(files).size()!=files.size()) throw exception(BAD_REQUEST);
        List<Long> current = db.queryForList("SELECT id FROM oa_notice_file WHERE tenant_id=? AND notice_id=? FOR UPDATE", Long.class, tenant(), id);
        for (Long file : files) {
            if (!current.contains(file) && db.update("UPDATE oa_notice_file SET notice_id=? WHERE tenant_id=? AND id=? AND owner_id=? AND notice_id IS NULL",
                    id, tenant(), file, getLoginUserId()) != 1) throw exception(FORBIDDEN);
        }
        for (Long file : current) {
            if (!files.contains(file)) db.update("UPDATE oa_notice_file SET notice_id=NULL WHERE tenant_id=? AND id=? AND notice_id=?", tenant(), file, id);
        }
    }

    @GetMapping("/my-page")
    public CommonResult<PageResult<NoticeRespVO>> page(@Valid PageParam page) {
        requireActive();
        var time = now();
        var user = getLoginUserId();
        Long count = db.queryForObject("SELECT COUNT(*) "+FROM+VISIBLE, Long.class, user, tenant(), time);
        var rows = db.query(SELECT+FROM+VISIBLE+" ORDER BY pinned DESC, COALESCE(p.publish_at,n.create_time) DESC,n.id DESC LIMIT ? OFFSET ?",
                ROW, user.toString(), user, tenant(), time, page.getPageSize(), offset(page));
        return success(new PageResult<>(rows, count));
    }

    void decorate(List<NoticeRespVO> rows) {
        requireActive();
        if (rows.isEmpty()) return;
        List<Object> args = new ArrayList<>(List.of(getLoginUserId().toString(),getLoginUserId(),tenant()));
        Map<Long,NoticeRespVO> byId = new HashMap<>();
        for (var row : rows) { args.add(row.getId()); byId.put(row.getId(),row); }
        String placeholders = String.join(",",Collections.nCopies(rows.size(),"?"));
        for (var extra : db.query(SELECT+FROM+" AND n.id IN ("+placeholders+")",ROW,args.toArray())) {
            var row = byId.get(extra.getId());
            row.setImportant(extra.getImportant()).setPinned(extra.getPinned()).setPublishAt(extra.getPublishAt()).setArchived(extra.getArchived());
        }
    }

    NoticeRespVO detail(Long id, boolean visible) {
        requireActive();
        var user = getLoginUserId();
        List<Object> params = new ArrayList<>(List.of(user.toString(),user,tenant(),id));
        if (visible) params.add(now());
        var rows = db.query(SELECT+",n.content "+FROM+" AND n.id=? "+(visible ? VISIBLE : ""), ROW, params.toArray());
        if (rows.isEmpty()) throw exception(NOT_FOUND);
        var row = rows.get(0);
        row.setCanViewReceipts(Boolean.TRUE.equals(row.getCanViewReceipts()) || permission.hasPermission("system:notice:update"));
        row.setAttachments(db.query("SELECT id,name FROM oa_notice_file WHERE tenant_id=? AND notice_id=? ORDER BY id",
                (rs,i)->new NoticeRespVO.Attachment(rs.getLong(1),rs.getString(2)),tenant(),id));
        row.setFileIds(row.getAttachments().stream().map(NoticeRespVO.Attachment::id).toList());
        return row;
    }

    @GetMapping("/my-get")
    public CommonResult<NoticeRespVO> get(@RequestParam Long id) { return success(detail(id,true)); }

    public record Action(@NotNull Long id) {}

    @PostMapping("/read")
    @Transactional
    public CommonResult<Boolean> read(@Valid @RequestBody Action action) { return record(action.id(),false); }

    @PostMapping("/confirm")
    @Transactional
    public CommonResult<Boolean> confirm(@Valid @RequestBody Action action) { return record(action.id(),true); }

    private CommonResult<Boolean> record(Long id, boolean confirm) {
        requireActive();
        var time = now();
        var found = db.queryForList("SELECT COALESCE(p.important,0) "+FROM+VISIBLE+" AND n.id=? FOR UPDATE", Integer.class,
                getLoginUserId(),tenant(),time,id);
        if (found.isEmpty()) throw exception(NOT_FOUND);
        if (confirm && found.get(0)==0) throw exception(BAD_REQUEST);
        db.update("""
                INSERT INTO oa_notice_receipt(tenant_id,notice_id,user_id,read_time,confirm_time) VALUES(?,?,?,?,?)
                ON DUPLICATE KEY UPDATE confirm_time=COALESCE(confirm_time,VALUES(confirm_time))
                """,tenant(),id,getLoginUserId(),time,confirm ? time : null);
        return success(true);
    }

    @PostMapping("/archive")
    @PreAuthorize("@ss.hasPermission('system:notice:update')")
    @Transactional
    public CommonResult<Boolean> archive(@Valid @RequestBody Action action) {
        detail(action.id(),false);
        db.update("""
                INSERT INTO oa_notice_policy(tenant_id,notice_id,archived,archived_by,archived_at) VALUES(?,?,1,?,?)
                ON DUPLICATE KEY UPDATE archived=1,archived_by=COALESCE(archived_by,VALUES(archived_by)),archived_at=COALESCE(archived_at,VALUES(archived_at))
                """,tenant(),action.id(),getLoginUserId(),now());
        // 归档即取消尚未投递的事件；已发送（SENT）记录保留。投递事务在抢占前会按公告策略加共享锁复核，见 ForayNotifyEventServiceImpl。
        db.update("UPDATE foray_notify_event SET status='DEAD', next_retry_at=NULL, last_error=?, update_time=?"
                        + " WHERE tenant_id=? AND deleted=false AND business_type='NOTICE' AND business_id=?"
                        + " AND status IN ('PENDING','FAILED','PROCESSING')",
                "公告已归档，取消投递", now(), tenant(), String.valueOf(action.id()));
        return success(true);
    }

    @GetMapping("/receipt-page")
    public CommonResult<PageResult<Map<String,Object>>> receipts(@RequestParam Long noticeId, @Valid PageParam page) {
        if (!detail(noticeId,false).getCanViewReceipts()) throw exception(FORBIDDEN);
        String from = " FROM system_users u LEFT JOIN oa_notice_receipt r ON r.tenant_id=u.tenant_id AND r.user_id=u.id AND r.notice_id=? "
                +"WHERE u.tenant_id=? AND ((u.status=0 AND u.deleted=0) OR r.user_id IS NOT NULL)";
        var rows = db.queryForList("SELECT u.id,u.id userId,u.nickname,r.read_time readTime,r.confirm_time confirmTime"+from+" ORDER BY u.id LIMIT ? OFFSET ?",
                noticeId,tenant(),page.getPageSize(),offset(page));
        return success(new PageResult<>(rows,db.queryForObject("SELECT COUNT(*)"+from,Long.class,noticeId,tenant())));
    }

    // Public infra URLs cannot enforce per-notice access. Keep private bytes outside public file routes.
    @PostMapping("/upload")
    @PreAuthorize("@ss.hasAnyPermissions('system:notice:create','system:notice:update')")
    public CommonResult<NoticeRespVO.Attachment> upload(@RequestParam MultipartFile file) throws IOException {
        requireActive();
        String name = file.getOriginalFilename();
        if (file.isEmpty() || file.getSize()>5*1024*1024 || name==null || name.length()>180
                || !name.matches("(?i)[^/\\\\\\p{Cntrl}]+\\.(pdf|png|jpe?g|txt|docx|xlsx)")) throw exception(BAD_REQUEST);
        var key = new GeneratedKeyHolder();
        byte[] bytes = file.getBytes();
        db.update(connection -> {
            var stmt = connection.prepareStatement("INSERT INTO oa_notice_file(tenant_id,owner_id,name,content) VALUES(?,?,?,?)",Statement.RETURN_GENERATED_KEYS);
            stmt.setLong(1,tenant()); stmt.setLong(2,getLoginUserId()); stmt.setString(3,name); stmt.setBytes(4,bytes);
            return stmt;
        },key);
        return success(new NoticeRespVO.Attachment(key.getKey().longValue(),name));
    }

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam Long noticeId, @RequestParam Long fileId) {
        detail(noticeId,true);
        var rows = db.query("SELECT name,content FROM oa_notice_file WHERE tenant_id=? AND notice_id=? AND id=?",
                (rs,i)->ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_OCTET_STREAM)
                        .header("X-Content-Type-Options","nosniff")
                        .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(rs.getString(1),StandardCharsets.UTF_8).build().toString())
                        .body(rs.getBytes(2)),tenant(),noticeId,fileId);
        if (rows.isEmpty()) throw exception(NOT_FOUND);
        return rows.get(0);
    }
}
