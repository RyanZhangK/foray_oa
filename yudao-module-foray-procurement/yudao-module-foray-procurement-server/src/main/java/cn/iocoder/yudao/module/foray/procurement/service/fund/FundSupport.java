package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.framework.security.core.LoginUser;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundIdempotencyDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundLedgerDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundVoucherDO;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundIdempotencyMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundLedgerMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundQueryMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.FundVoucherMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.system.api.permission.PermissionApi;
import cn.iocoder.yudao.module.system.api.tenant.ForayTenantResolver;
import cn.iocoder.yudao.module.system.api.user.AdminUserApi;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import cn.iocoder.yudao.module.system.api.dept.DeptApi;
import cn.iocoder.yudao.module.system.api.dept.dto.DeptRespDTO;
import jakarta.annotation.Resource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Supplier;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 采购资金公共支撑：登录态/权限/真实财务判定、用户快照、幂等守卫、流水与凭证。
 */
@Component
public class FundSupport {

    public static final int MAX_VOUCHER_SIZE = 10 * 1024 * 1024;

    @Resource
    private PermissionApi permissionApi;
    @Resource
    private AdminUserApi adminUserApi;
    @Resource
    private DeptApi deptApi;
    @Resource
    private FundQueryMapper queryMapper;
    @Resource
    private FundIdempotencyMapper idempotencyMapper;
    @Resource
    private FundLedgerMapper ledgerMapper;
    @Resource
    private FundVoucherMapper voucherMapper;

    public Long loginUserId() {
        Long id = SecurityFrameworkUtils.getLoginUserId();
        if (id == null) {
            throw new AccessDeniedException("未登录");
        }
        return id;
    }

    /**
     * 当前登录租户，资金数据查询/写入的隔离边界。
     *
     * <p>单组织部署（{@code yudao.tenant.enable=false}）下登录 token 可能不携带 tenantId，
     * 由 {@link ForayTenantResolver} 按“登录会话 → 线程上下文 → 单组织固定租户 1”解析；
     * 显式给出但非正数的租户视为非法，绝不静默回落或放行。</p>
     */
    public Long loginTenantId() {
        loginUserId();
        LoginUser loginUser = SecurityFrameworkUtils.getLoginUser();
        if (loginUser != null && loginUser.getTenantId() != null && loginUser.getTenantId() <= 0) {
            throw new AccessDeniedException("非法租户");
        }
        Long tenantId = ForayTenantResolver.resolve();
        if (tenantId == null || tenantId <= 0) {
            throw new AccessDeniedException("无法解析租户");
        }
        return tenantId;
    }

    public String loginName() {
        Long id = loginUserId();
        AdminUserRespDTO u = user(id);
        return u == null ? String.valueOf(id) : displayName(u);
    }

    public boolean hasPerm(Long userId, String permission) {
        if (userId == null) return false;
        try {
            Boolean v = permissionApi.hasAnyPermissions(userId, permission).getCheckedData();
            return Boolean.TRUE.equals(v);
        } catch (Exception e) {
            return false;
        }
    }

    public void requirePerm(String permission) {
        if (!hasPerm(loginUserId(), permission)) {
            throw new AccessDeniedException("无权限: " + permission);
        }
    }

    /** 真实财务角色（唯一财务身份来源，角色 25701）。 */
    public boolean realFinance(Long userId) {
        if (userId == null) return false;
        try {
            Boolean v = permissionApi.hasAnyRoles(userId, FundConstants.ROLE_CODE_FINANCE).getCheckedData();
            return Boolean.TRUE.equals(v);
        } catch (Exception e) {
            return false;
        }
    }

    /** 只读财务范围（财务/队长/统计查看者），绝不用于写授权。 */
    public boolean allFinance(Long userId) {
        return hasPerm(userId, FundConstants.PERM_STATS_QUERY)
                || hasPerm(userId, FundConstants.PERM_LEDGER_QUERY);
    }

    public boolean handler(Long userId) {
        return hasPerm(userId, FundConstants.PERM_REPAYMENT_CREATE) && !allFinance(userId);
    }

    public AdminUserRespDTO user(Long id) {
        if (id == null) return null;
        try {
            CommonResult<AdminUserRespDTO> r = adminUserApi.getUser(id);
            return r != null && r.isSuccess() ? r.getData() : null;
        } catch (Exception e) {
            return null;
        }
    }

    public AdminUserRespDTO requireEnabledUser(Long id) {
        AdminUserRespDTO u = user(id);
        if (u == null) return null;
        return u;
    }

    public boolean enabled(AdminUserRespDTO u) {
        return u != null && Objects.equals(u.getStatus(), 0);
    }

    public String displayName(AdminUserRespDTO u) {
        if (u == null) return null;
        if (u.getNickname() != null && !u.getNickname().isBlank()) return u.getNickname();
        return u.getUsername();
    }

    public String deptName(Long deptId) {
        if (deptId == null) return null;
        try {
            DeptRespDTO d = deptApi.getDept(deptId).getCheckedData();
            return d == null ? null : d.getName();
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 数值工具 ====================

    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    public static BigDecimal scale(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal maxZero(BigDecimal v) {
        return nz(v).compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO.setScale(2) : scale(v);
    }

    public static String money(BigDecimal v) {
        return scale(v).toPlainString();
    }

    public static BigDecimal dec(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal) return (BigDecimal) v;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        return new BigDecimal(s);
    }

    public static Long lng(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).longValue();
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        return Long.valueOf(s);
    }

    public static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    public static Map<String, Object> page(List<?> all, Integer pageNo, Integer pageSize) {
        int p = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int sz = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 1000);
        int from = Math.min(all.size(), (p - 1) * sz);
        int to = Math.min(all.size(), from + sz);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("list", all.subList(from, to));
        r.put("total", all.size());
        return r;
    }

    public static Map<String, Object> map(Object v) {
        if (v instanceof Map) {
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) v;
            return m;
        }
        return new LinkedHashMap<>();
    }

    public static List<Map<String, Object>> maps(Object v) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof Collection) {
            for (Object o : (Collection<?>) v) out.add(map(o));
        }
        return out;
    }

    public static List<Long> longs(Object v) {
        List<Long> out = new ArrayList<>();
        if (v instanceof Collection) {
            for (Object o : (Collection<?>) v) {
                Long x = lng(o);
                if (x != null) out.add(x);
            }
        }
        return out;
    }

    // ==================== 幂等 ====================

    public static String hash(Object payload) {
        try {
            String json = JsonUtils.toJsonString(payload);
            Map<String, Object> sorted = new TreeMap<>();
            sorted.put("p", json);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(json.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 幂等守卫：同一 (tenant, operator, domain, key) + 同摘要重放返回当前 VO；不同摘要报冲突。
     * 必须在调用方事务内执行（插入占位与业务落账同事务）。
     */
    public <T> T execute(String domain, String key, Object payload, String resultType,
                         Function<Long, T> replay, Function<T, Long> idOf, Supplier<T> action) {
        Long uid = loginUserId();
        if (key == null || key.isBlank()) {
            throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        }
        if (key.length() > 64 || !key.matches("[A-Za-z0-9_\\-:.]{1,64}")) {
            throw exception(FUND_PARAM_INVALID);
        }
        String h = hash(Map.of("domain", domain, "operator", uid, "payload", payload));
        FundIdempotencyDO row = FundIdempotencyDO.builder()
                .tenantId(loginTenantId())
                .operatorId(uid).bizDomain(domain).requestKey(key).requestHash(h).build();
        try {
            idempotencyMapper.insert(row);
        } catch (DuplicateKeyException e) {
            FundIdempotencyDO existing = idempotencyMapper.selectOne(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundIdempotencyDO>().eq(FundIdempotencyDO::getTenantId, loginTenantId())
                            .eq(FundIdempotencyDO::getOperatorId, uid)
                            .eq(FundIdempotencyDO::getBizDomain, domain)
                            .eq(FundIdempotencyDO::getRequestKey, key));
            if (existing == null) {
                throw exception(FUND_IDEMPOTENCY_IN_PROGRESS);
            }
            if (!Objects.equals(existing.getRequestHash(), h)) {
                throw exception(FUND_IDEMPOTENCY_CONFLICT);
            }
            if (existing.getResultId() == null) {
                throw exception(FUND_IDEMPOTENCY_IN_PROGRESS);
            }
            return replay.apply(existing.getResultId());
        }
        T result = action.get();
        Long id = idOf.apply(result);
        row.setResultType(resultType);
        row.setResultId(id);
        idempotencyMapper.updateById(row);
        return result;
    }

    // ==================== 流水 ====================

    public FundLedgerDO appendLedger(FundLedgerDO.FundLedgerDOBuilder b) {
        Long uid = loginUserId();
        FundLedgerDO e = b.tenantId(loginTenantId()).operatorId(uid).operatorName(loginName())
                .operateTime(LocalDateTime.now()).result("SUCCESS").build();
        ledgerMapper.insert(e);
        return e;
    }

    public String voucherIdsCsv(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    public List<Long> voucherIds(String csv) {
        List<Long> out = new ArrayList<>();
        if (csv == null || csv.isBlank()) return out;
        for (String s : csv.split(",")) {
            if (!s.isBlank()) {
                try { out.add(Long.valueOf(s.trim())); } catch (NumberFormatException ignored) { }
            }
        }
        return out;
    }

    /**
     * 将上传的凭证挂接到业务对象。凭证必须存在、为当前登录人上传、尚未挂接。
     */
    public void linkVouchers(List<Long> voucherIds, String bizType, Long bizId, Long applicationId) {
        if (voucherIds == null || voucherIds.isEmpty()) return;
        Long uid = loginUserId();
        for (Long vid : voucherIds) {
            FundVoucherDO v = voucherMapper.selectByIdAndTenant(vid, loginTenantId());
            if (v == null) throw exception(FUND_VOUCHER_NOT_EXISTS);
            if (v.getBizType() != null && v.getBizId() != null) throw exception(FUND_VOUCHER_ALREADY_LINKED);
            if (!Objects.equals(v.getUploaderUserId(), uid)) throw exception(FUND_VOUCHER_UPLOADER_MISMATCH);
            v.setBizType(bizType);
            v.setBizId(bizId);
            if (v.getApplicationId() == null) v.setApplicationId(applicationId);
            voucherMapper.updateById(v);
        }
    }

    public List<Long> voucherIdsOf(String bizType, Long bizId) {
        List<FundVoucherDO> list = voucherMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundVoucherDO>().eq(FundVoucherDO::getTenantId, loginTenantId())
                        .eq(FundVoucherDO::getBizType, bizType)
                        .eq(FundVoucherDO::getBizId, bizId));
        List<Long> ids = new ArrayList<>();
        for (FundVoucherDO v : list) ids.add(v.getId());
        return ids;
    }

}
