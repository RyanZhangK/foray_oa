package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import cn.iocoder.yudao.module.system.api.user.dto.AdminUserRespDTO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.annotation.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/** OA-29 应退（可退）返还：登记、确认实收、作废。 */
@Service
public class FundReturnService {

    @Resource private FundSupport support;
    @Resource private FundLedgerService ledgerService;
    @Resource private FundReceivableReturnMapper returnMapper;
    @Resource private FundReceivableReturnItemMapper itemMapper;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundRepaymentItemMapper repaymentItemMapper;
    @Resource private FundRefundItemMapper refundItemMapper;
    @Resource private FundLedgerMapper ledgerMapper;
    @Resource private FundRepaymentMapper repaymentMapper;
    @Resource private FundReconciliationMapper reconciliationMapper;
    @Resource private FundQueryMapper queryMapper;
    @Resource private ProcurementApplicationMapper applicationMapper;

    private static final String P = FundConstants.PERM_RECEIVABLE_RETURN_CREATE;
    private static final String P_CONFIRM = FundConstants.PERM_RECEIVABLE_RETURN_CONFIRM;
    private static final String P_VOID = FundConstants.PERM_RECEIVABLE_RETURN_VOID;
    private static final String P_QUERY = FundConstants.PERM_RECEIVABLE_RETURN_QUERY;

    // ==================== 快照计算 ====================

    private BigDecimal netOf(FundPaymentDO pay) {
        BigDecimal eff = FundSupport.maxZero(FundSupport.nz(pay.getAmount()).subtract(FundSupport.nz(pay.getReversedAmount())));
        BigDecimal rf = FundSupport.maxZero(queryMapper.sumRefundEffectiveByPayment(pay.getId(), support.loginTenantId()));
        return FundSupport.maxZero(eff.subtract(rf));
    }

    private BigDecimal cOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumConfirmedByPayment(pay.getId(), support.loginTenantId()));
    }

    private BigDecimal tOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumReturnConfirmedByPayment(pay.getId(), support.loginTenantId()));
    }

    private BigDecimal inFlightOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumInFlightReturnByPayment(pay.getId(), support.loginTenantId()));
    }

    /** 可返还上限 R0 = max(0, C-net)（按实际事件重算的近似，等价于净已确认归还）。 */
    private BigDecimal r0Of(FundPaymentDO pay) {
        return FundSupport.maxZero(cOf(pay).subtract(netOf(pay)));
    }

    private BigDecimal reasonOfInFlight(FundPaymentDO pay, Long excludeReturnId) {
        List<FundReceivableReturnItemDO> items = itemMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnItemDO>().eq(FundReceivableReturnItemDO::getTenantId, support.loginTenantId())
                .eq(FundReceivableReturnItemDO::getPaymentId, pay.getId()));
        BigDecimal sum = BigDecimal.ZERO;
        for (FundReceivableReturnItemDO it : items) {
            if (excludeReturnId != null && Objects.equals(it.getReturnId(), excludeReturnId)) continue;
            FundReceivableReturnDO h = returnMapper.selectByIdAndTenant(it.getReturnId(), support.loginTenantId());
            if (h != null && "PENDING_CONFIRM".equals(h.getStatus())) sum = sum.add(FundSupport.nz(it.getAmount()));
        }
        return sum;
    }

    // ==================== 创建 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> create(Map<String, Object> body) {
        Long uid = support.loginUserId();
        Long payerId = FundSupport.lng(body.get("payerUserId"));
        if (payerId == null) payerId = uid;
        boolean canCreateForOthers = support.hasPerm(uid, P);
        if (!Objects.equals(payerId, uid) && !canCreateForOthers) {
            throw new AccessDeniedException("无权为他人登记应退返还");
        }
        final Long payer = payerId;
        String key = FundSupport.str(body.get("idempotencyKey"));
        if (key == null || key.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.remove("idempotencyKey");
        return support.execute("RECEIVABLE_RETURN_CREATE", key, payload, "RECEIVABLE_RETURN", this::getVO,
                v -> FundSupport.lng(v.get("id")), () -> doCreate(body, payer));
    }

    private Map<String, Object> doCreate(Map<String, Object> body, Long payerId) {
        AdminUserRespDTO payer = support.user(payerId);
        if (payer == null) throw exception(FUND_RECEIVABLE_RETURN_PAYER_MISMATCH);
        if (!support.enabled(payer)) throw exception(FUND_RECEIVABLE_RETURN_PAYER_DISABLED);
        List<Map<String, Object>> items = FundSupport.maps(body.get("items"));
        if (items.isEmpty()) throw exception(FUND_RECEIVABLE_RETURN_ITEMS_EMPTY);
        List<Long> voucherIds = FundSupport.longs(body.get("voucherFileIds"));
        if (voucherIds.isEmpty()) throw exception(FUND_RECEIVABLE_RETURN_VOUCHER_REQUIRED);
        BigDecimal total = FundSupport.dec(body.get("totalAmount"));
        if (total == null || total.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_RECEIVABLE_RETURN_AMOUNT_INVALID);
        total = FundSupport.scale(total);
        LocalDate returnDate = parseDate(body.get("returnDate"));
        if (returnDate == null || returnDate.isAfter(LocalDate.now())) throw exception(FUND_PARAM_INVALID);

        Set<Long> seen = new HashSet<>();
        List<FundPaymentDO> pays = new ArrayList<>();
        Set<Long> appIds = new TreeSet<>();
        for (Map<String, Object> it : items) {
            Long paymentId = FundSupport.lng(it.get("paymentId"));
            BigDecimal amount = FundSupport.dec(it.get("amount"));
            if (paymentId == null) throw exception(FUND_PARAM_INVALID);
            if (!seen.add(paymentId)) throw exception(FUND_RECEIVABLE_RETURN_ITEM_DUPLICATE);
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_RECEIVABLE_RETURN_AMOUNT_INVALID);
            FundPaymentDO pay = paymentMapper.selectByIdAndTenant(paymentId, support.loginTenantId());
            if (pay == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            if (!"PERSONAL".equals(pay.getSourceType())) throw exception(FUND_RECEIVABLE_RETURN_PAYMENT_NOT_PERSONAL);
            if (!Objects.equals(pay.getPayerUserId(), payerId)) throw exception(FUND_RECEIVABLE_RETURN_PAYER_MISMATCH);
            pays.add(pay);
            if (pay.getApplicationId() != null) appIds.add(pay.getApplicationId());
        }
        // 锁序：application ASC → payment ASC
        for (Long appId : appIds) lockApplication(appId);
        Map<Long, FundPaymentDO> locked = new TreeMap<>();
        for (Long pid : new TreeSet<>(seen)) {
            FundPaymentDO lp = paymentMapper.selectByIdForUpdate(pid, support.loginTenantId());
            if (lp == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            locked.put(pid, lp);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Map<String, Object> it : items) {
            Long paymentId = FundSupport.lng(it.get("paymentId"));
            BigDecimal amount = FundSupport.scale(FundSupport.dec(it.get("amount")));
            FundPaymentDO pay = locked.get(paymentId);
            BigDecimal avail = r0Of(pay).subtract(tOf(pay)).subtract(inFlightOf(pay));
            if (amount.compareTo(FundSupport.maxZero(avail)) > 0) throw exception(FUND_RECEIVABLE_RETURN_EXCEEDS_RECEIVABLE);
            sum = sum.add(amount);
        }
        if (sum.compareTo(total) != 0) throw exception(FUND_RECEIVABLE_RETURN_TOTAL_MISMATCH);

        FundReceivableReturnDO h = FundReceivableReturnDO.builder()
                .tenantId(support.loginTenantId())
                .returnNo("TMP").payerUserId(payerId).payerName(support.displayName(payer))
                .returnDate(returnDate).totalAmount(total).status("PENDING_CONFIRM")
                .voucherFileIds(support.voucherIdsCsv(voucherIds))
                .remark(FundSupport.str(body.get("remark"))).build();
        returnMapper.insert(h);
        h.setReturnNo("RT" + h.getId());
        returnMapper.updateById(h);
        Long commonApp = null;
        for (FundPaymentDO p : locked.values()) {
            if (p.getApplicationId() != null) {
                if (commonApp == null) commonApp = p.getApplicationId();
                else if (!Objects.equals(commonApp, p.getApplicationId())) commonApp = -1L;
            }
        }
        for (Map<String, Object> it : items) {
            Long paymentId = FundSupport.lng(it.get("paymentId"));
            FundPaymentDO pay = locked.get(paymentId);
            BigDecimal amount = FundSupport.scale(FundSupport.dec(it.get("amount")));
            itemMapper.insert(FundReceivableReturnItemDO.builder().tenantId(support.loginTenantId())
                    .returnId(h.getId()).paymentId(pay.getId()).applicationId(pay.getApplicationId())
                    .purchaseId(pay.getPurchaseId()).amount(amount).build());
        }
        support.linkVouchers(voucherIds, "RECEIVABLE_RETURN", h.getId(), commonApp != null && commonApp > 0 ? commonApp : null);
        // 台账：按明细记录登记事件，便于按明细重建
        for (Map<String, Object> it : items) {
            FundPaymentDO pay = locked.get(FundSupport.lng(it.get("paymentId")));
            BigDecimal amount = FundSupport.scale(FundSupport.dec(it.get("amount")));
            support.appendLedger(FundLedgerDO.builder().bizType("RECEIVABLE_RETURN_REGISTERED")
                    .applicationId(pay.getApplicationId()).purchaseId(pay.getPurchaseId()).paymentId(pay.getId())
                    .receivableReturnId(h.getId()).amount(amount)
                    .voucherIds(support.voucherIdsCsv(voucherIds))
                    .reason(FundSupport.str(body.get("remark"))));
        }
        return getVO(h.getId());
    }

    private void lockApplication(Long applicationId) {
        applicationMapper.selectByIdForUpdate(applicationId);
    }

    private LocalDate parseDate(Object v) {
        if (v == null) return null;
        try { return LocalDate.parse(String.valueOf(v).trim()); } catch (Exception e) { return null; }
    }

    // ==================== 查询 ====================

    @Transactional(readOnly = true)
    public Map<String, Object> get(Long id) {
        Long uid = support.loginUserId();
        FundReceivableReturnDO h = returnMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (h == null) throw exception(FUND_RECEIVABLE_RETURN_NOT_EXISTS);
        boolean ok = Objects.equals(h.getPayerUserId(), uid)
                || (support.allFinance(uid) && support.hasPerm(uid, P_QUERY));
        if (!ok) throw new AccessDeniedException("无权查看该应退返还登记");
        return getVO(id);
    }

    public Map<String, Object> getVO(Long id) {
        FundReceivableReturnDO h = returnMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (h == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", h.getId());
        m.put("returnNo", h.getReturnNo());
        m.put("payerUserId", h.getPayerUserId());
        m.put("payerName", h.getPayerName());
        m.put("returnDate", h.getReturnDate() == null ? null : h.getReturnDate().toString());
        m.put("totalAmount", FundSupport.money(h.getTotalAmount()));
        m.put("status", h.getStatus());
        m.put("remark", h.getRemark());
        m.put("voucherFileIds", support.voucherIds(h.getVoucherFileIds()));
        m.put("createdAt", h.getCreateTime() == null ? null : h.getCreateTime().toString());
        List<FundReceivableReturnItemDO> items = itemMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnItemDO>().eq(FundReceivableReturnItemDO::getTenantId, support.loginTenantId())
                .eq(FundReceivableReturnItemDO::getReturnId, id).orderByAsc(FundReceivableReturnItemDO::getId));
        List<Map<String, Object>> its = new ArrayList<>();
        for (FundReceivableReturnItemDO it : items) its.add(itemVO(it, h));
        m.put("items", its);
        List<FundLedgerDO> hist = ledgerMapper.selectList(new LambdaQueryWrapper<FundLedgerDO>().eq(FundLedgerDO::getTenantId, support.loginTenantId())
                .eq(FundLedgerDO::getReceivableReturnId, id).orderByAsc(FundLedgerDO::getId));
        List<Map<String, Object>> hs = new ArrayList<>();
        for (FundLedgerDO e : hist) {
            Map<String, Object> em = new LinkedHashMap<>();
            em.put("id", e.getId());
            em.put("bizType", e.getBizType());
            em.put("amount", FundSupport.money(e.getAmount()));
            em.put("reason", e.getReason());
            em.put("operatorId", e.getOperatorId());
            em.put("operatorName", e.getOperatorName());
            em.put("operateTime", e.getOperateTime() == null ? null : e.getOperateTime().toString());
            em.put("result", e.getResult());
            hs.add(em);
        }
        m.put("history", hs);
        return m;
    }

    private Map<String, Object> itemVO(FundReceivableReturnItemDO it, FundReceivableReturnDO h) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", it.getId());
        m.put("paymentId", it.getPaymentId());
        m.put("applicationId", it.getApplicationId());
        m.put("purchaseId", it.getPurchaseId());
        m.put("amount", FundSupport.money(it.getAmount()));
        m.put("confirmedAmount", FundSupport.money(it.getConfirmedAmount()));
        m.put("reversedAmount", FundSupport.money(it.getReversedAmount()));
        m.put("voidedAmount", FundSupport.money(it.getVoidedAmount()));
        BigDecimal eff = FundSupport.maxZero(FundSupport.nz(it.getConfirmedAmount()).subtract(FundSupport.nz(it.getReversedAmount())));
        String st;
        if ("VOIDED".equals(h.getStatus())) st = "VOIDED";
        else if ("PENDING_CONFIRM".equals(h.getStatus())) st = "PENDING_CONFIRM";
        else if (eff.compareTo(FundSupport.nz(it.getAmount())) >= 0) st = "CONFIRMED";
        else if (eff.compareTo(BigDecimal.ZERO) > 0) st = "PARTIAL_CONFIRM";
        else if (FundSupport.nz(it.getConfirmedAmount()).compareTo(BigDecimal.ZERO) > 0) st = "REVERSED";
        else st = "PENDING_CONFIRM";
        m.put("status", st);
        return m;
    }

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> myPage(Map<String, Object> query, Integer pageNo, Integer pageSize) {
        // AUD-09：本人列表仅要求登录；强制 payerUserId=当前登录人，忽略请求里的筛选（不得越权看他人）
        Long uid = support.loginUserId();
        Map<String, Object> q = query == null ? new LinkedHashMap<>() : new LinkedHashMap<>(query);
        q.put("payerUserId", uid);
        return pageInternal(q, pageNo, pageSize);
    }

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> page(Map<String, Object> query, Integer pageNo, Integer pageSize) {
        support.requirePerm(P_QUERY);
        Long uid = support.loginUserId();
        Map<String, Object> q = query == null ? new LinkedHashMap<>() : new LinkedHashMap<>(query);
        // 非财务（allFinance=false）即便持有 query 权限也只能看本人；财务可看全部
        if (!support.allFinance(uid)) {
            q.put("payerUserId", uid);
        }
        return pageInternal(q, pageNo, pageSize);
    }

    private PageResult<Map<String, Object>> pageInternal(Map<String, Object> query, Integer pageNo, Integer pageSize) {
        int pn = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int ps = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        LambdaQueryWrapper<FundReceivableReturnDO> w = new LambdaQueryWrapper<FundReceivableReturnDO>().eq(FundReceivableReturnDO::getTenantId, support.loginTenantId());
        if (query.get("payerUserId") != null) w.eq(FundReceivableReturnDO::getPayerUserId, FundSupport.lng(query.get("payerUserId")));
        if (query.get("status") != null) w.eq(FundReceivableReturnDO::getStatus, FundSupport.str(query.get("status")));
        if (query.get("keyword") != null && !FundSupport.str(query.get("keyword")).isBlank()) {
            w.like(FundReceivableReturnDO::getReturnNo, FundSupport.str(query.get("keyword")).trim());
        }
        w.orderByDesc(FundReceivableReturnDO::getId);
        Page<FundReceivableReturnDO> p = returnMapper.selectPage(new Page<>(pn, ps), w);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FundReceivableReturnDO h : p.getRecords()) rows.add(getVO(h.getId()));
        return new PageResult<>(rows, p.getTotal());
    }

    // ==================== 确认 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> confirm(Long id, Map<String, Object> body) {
        // G9：授权必须先于幂等重放与任何对象查询；权限与真实财务角色（25701）同时满足才放行
        requireRealFinance(P_CONFIRM, "仅真实财务可确认应退返还");
        String key = FundSupport.str(body == null ? null : body.get("idempotencyKey"));
        if (key == null || key.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        Map<String, Object> payload = new LinkedHashMap<>();
        if (body != null) { payload.putAll(body); payload.remove("idempotencyKey"); }
        payload.put("id", id);
        return support.execute("RECEIVABLE_RETURN_CONFIRM", key, payload, "RECEIVABLE_RETURN",
                this::getVO, v -> FundSupport.lng(v.get("id")), () -> doConfirm(id, body));
    }

    private Map<String, Object> doConfirm(Long id, Map<String, Object> body) {
        Long uid = support.loginUserId();
        // 锁前只做定位；锁序：application(id ASC) → payment(id ASC) → return header → items(FOR UPDATE 重读)
        List<FundReceivableReturnItemDO> rawItems = itemMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnItemDO>().eq(FundReceivableReturnItemDO::getTenantId, support.loginTenantId())
                .eq(FundReceivableReturnItemDO::getReturnId, id));
        if (rawItems.isEmpty()) throw exception(FUND_RECEIVABLE_RETURN_ITEMS_EMPTY);
        Set<Long> appIds = new TreeSet<>();
        Set<Long> paymentIds = new TreeSet<>();
        for (FundReceivableReturnItemDO it : rawItems) {
            if (it.getApplicationId() != null) appIds.add(it.getApplicationId());
            if (it.getPaymentId() != null) paymentIds.add(it.getPaymentId());
        }
        lockApplications(appIds);
        Map<Long, FundPaymentDO> locked = new TreeMap<>();
        for (Long pid : paymentIds) {
            FundPaymentDO p = paymentMapper.selectByIdForUpdate(pid, support.loginTenantId());
            if (p == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            locked.put(pid, p);
        }
        FundReceivableReturnDO h = returnMapper.selectByIdForUpdate(id, support.loginTenantId());
        if (h == null) throw exception(FUND_RECEIVABLE_RETURN_NOT_EXISTS);
        if (!"PENDING_CONFIRM".equals(h.getStatus())) throw exception(FUND_RECEIVABLE_RETURN_STATUS_CONFLICT);
        List<FundReceivableReturnItemDO> items = new ArrayList<>();
        for (FundReceivableReturnItemDO raw : rawItems) {
            FundReceivableReturnItemDO lockedItem = itemMapper.selectByIdForUpdate(raw.getId(), support.loginTenantId());
            if (lockedItem != null) items.add(lockedItem);
        }
        for (FundReceivableReturnItemDO it : items) {
            FundPaymentDO p = locked.get(it.getPaymentId());
            BigDecimal r0 = r0Of(p);
            BigDecimal t = tOf(p);
            BigDecimal inFlight = inFlightOf(p);
            // 当前确认后 T + inFlight 仍需 ≤ R0
            if (t.add(inFlight).compareTo(r0) > 0) throw exception(FUND_RECEIVABLE_RETURN_CONFLICT);
            BigDecimal availForThis = r0.subtract(t).subtract(inFlight.subtract(FundSupport.nz(it.getAmount())));
            if (availForThis.compareTo(FundSupport.nz(it.getAmount())) < 0) throw exception(FUND_RECEIVABLE_RETURN_CONFLICT);
        }
        for (FundReceivableReturnItemDO it : items) {
            FundPaymentDO p = locked.get(it.getPaymentId());
            it.setConfirmedAmount(FundSupport.nz(it.getConfirmedAmount()).add(FundSupport.nz(it.getAmount())));
            itemMapper.updateById(it);
            support.appendLedger(FundLedgerDO.builder().bizType("RECEIVABLE_RETURN_CONFIRMED")
                    .applicationId(p.getApplicationId()).purchaseId(p.getPurchaseId()).paymentId(p.getId())
                    .receivableReturnId(h.getId()).receivableReturnItemId(it.getId())
                    .amount(FundSupport.nz(it.getAmount())).reason(FundSupport.str(body == null ? null : body.get("remark"))));
        }
        h.setStatus("CONFIRMED");
        returnMapper.updateById(h);
        // AUD-10：确认返还只产生上面的 RECEIVABLE_RETURN_CONFIRMED 流水；OPEN 对账的自动解决只做状态迁移，
        // 复用统一 autoResolve（不写 RECONCILE_RESOLVED、不二次入账），并按 payment 逐个触发
        for (Long pid : locked.keySet()) {
            ledgerService.autoResolve(pid, uid);
        }
        return getVO(id);
    }

    private void requireRealFinance(String permission, String message) {
        Long uid = support.loginUserId();
        if (!support.hasPerm(uid, permission) || !support.realFinance(uid)) {
            throw new AccessDeniedException(message);
        }
    }

    private void lockApplications(Set<Long> appIds) {
        // 采购申请锁由各自 service 统一使用 FOR UPDATE；此处无 mapper 依赖时由数据库行锁在支付锁前生效的要求
        // 通过在 payment 上加锁前先以 application 维度执行一次空更新（见 FundPurchaseService.lockApplicationRow）
        for (Long appId : appIds) {
            applicationMapper.selectByIdForUpdate(appId);
        }
    }

    // ==================== 作废 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> voidReturn(Long id, Map<String, Object> body) {
        // G9：与确认一致，授权必须早于幂等重放与对象查询；仅菜单权限不含真实财务角色时拒绝
        requireRealFinance(P_VOID, "仅真实财务可作废应退返还");
        String key = FundSupport.str(body == null ? null : body.get("idempotencyKey"));
        if (key == null || key.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        Map<String, Object> payload = new LinkedHashMap<>();
        if (body != null) { payload.putAll(body); payload.remove("idempotencyKey"); }
        payload.put("id", id);
        return support.execute("RECEIVABLE_RETURN_VOID", key, payload, "RECEIVABLE_RETURN",
                this::getVO, v -> FundSupport.lng(v.get("id")), () -> doVoid(id, body));
    }

    private Map<String, Object> doVoid(Long id, Map<String, Object> body) {
        String reason = FundSupport.str(body == null ? null : body.get("reason"));
        if (reason == null || reason.isBlank()) throw exception(FUND_RECONCILE_REASON_REQUIRED);
        // 锁前只做定位；锁序：application(id ASC) → payment(id ASC) → return header → items(FOR UPDATE 重读)
        List<FundReceivableReturnItemDO> rawItems = itemMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnItemDO>().eq(FundReceivableReturnItemDO::getTenantId, support.loginTenantId())
                .eq(FundReceivableReturnItemDO::getReturnId, id));
        Set<Long> appIds = new TreeSet<>();
        Set<Long> paymentIds = new TreeSet<>();
        for (FundReceivableReturnItemDO it : rawItems) {
            if (it.getApplicationId() != null) appIds.add(it.getApplicationId());
            if (it.getPaymentId() != null) paymentIds.add(it.getPaymentId());
        }
        lockApplications(appIds);
        for (Long pid : paymentIds) {
            if (paymentMapper.selectByIdForUpdate(pid, support.loginTenantId()) == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
        }
        FundReceivableReturnDO h = returnMapper.selectByIdForUpdate(id, support.loginTenantId());
        if (h == null) throw exception(FUND_RECEIVABLE_RETURN_NOT_EXISTS);
        if (!"PENDING_CONFIRM".equals(h.getStatus())) throw exception(FUND_RECEIVABLE_RETURN_STATUS_CONFLICT);
        List<FundReceivableReturnItemDO> items = new ArrayList<>();
        for (FundReceivableReturnItemDO raw : rawItems) {
            FundReceivableReturnItemDO lockedItem = itemMapper.selectByIdForUpdate(raw.getId(), support.loginTenantId());
            if (lockedItem != null) items.add(lockedItem);
        }
        for (FundReceivableReturnItemDO it : items) {
            BigDecimal remaining = FundSupport.nz(it.getAmount()).subtract(FundSupport.nz(it.getConfirmedAmount()))
                    .add(FundSupport.nz(it.getReversedAmount())).subtract(FundSupport.nz(it.getVoidedAmount()));
            if (remaining.compareTo(BigDecimal.ZERO) > 0) {
                it.setVoidedAmount(FundSupport.nz(it.getVoidedAmount()).add(remaining));
                itemMapper.updateById(it);
                support.appendLedger(FundLedgerDO.builder().bizType("RECEIVABLE_RETURN_VOIDED")
                        .applicationId(it.getApplicationId()).purchaseId(it.getPurchaseId()).paymentId(it.getPaymentId())
                        .receivableReturnId(h.getId()).receivableReturnItemId(it.getId()).amount(remaining).reason(reason));
            }
        }
        h.setStatus("VOIDED");
        returnMapper.updateById(h);
        return getVO(id);
    }
}
