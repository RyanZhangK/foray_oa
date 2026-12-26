package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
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
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/** OA-28 退款登记、对账处理与自检。 */
@Service
public class FundRefundService {

    @Resource private FundSupport support;
    @Resource private FundRefundMapper refundMapper;
    @Resource private FundRefundItemMapper refundItemMapper;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundRepaymentMapper repaymentMapper;
    @Resource private FundRepaymentItemMapper repaymentItemMapper;
    @Resource private FundReconciliationMapper reconciliationMapper;
    @Resource private FundLedgerMapper ledgerMapper;
    @Resource private FundQueryMapper queryMapper;
    @Resource private ProcurementApplicationMapper applicationMapper;
    @Resource private FundLedgerService ledgerService;

    // ==================== 退款创建 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> createRefund(Map<String, Object> body) {
        Long uid = support.loginUserId();
        support.requirePerm(FundConstants.PERM_REFUND_CREATE);
        String key = FundSupport.str(body.get("idempotencyKey"));
        if (key == null || key.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.remove("idempotencyKey");
        return support.execute("REFUND_CREATE", key, payload, "REFUND", this::getRefundVO,
                v -> FundSupport.lng(v.get("id")), () -> doCreateRefund(body));
    }

    private Map<String, Object> doCreateRefund(Map<String, Object> body) {
        Long uid = support.loginUserId();
        Long applicationId = FundSupport.lng(body.get("applicationId"));
        LocalDate refundDate = parseDate(body.get("refundDate"));
        BigDecimal total = FundSupport.dec(body.get("totalAmount"));
        String reason = FundSupport.str(body.get("reason"));
        if (reason == null || reason.isBlank()) throw exception(FUND_REFUND_REASON_REQUIRED);
        if (refundDate == null || refundDate.isAfter(LocalDate.now())) throw exception(FUND_PARAM_INVALID);
        if (total == null || total.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_PARAM_INVALID);
        total = FundSupport.scale(total);
        List<Map<String, Object>> allocs = FundSupport.maps(body.get("allocations"));
        if (allocs.isEmpty()) throw exception(FUND_PARAM_INVALID);
        List<Long> voucherIds = FundSupport.longs(body.get("voucherFileIds"));

        Set<Long> seen = new HashSet<>();
        List<FundPaymentDO> pays = new ArrayList<>();
        Set<Long> appIds = new TreeSet<>();
        for (Map<String, Object> a : allocs) {
            Long paymentId = FundSupport.lng(a.get("paymentId"));
            BigDecimal amount = FundSupport.dec(a.get("amount"));
            if (paymentId == null) throw exception(FUND_PARAM_INVALID);
            if (!seen.add(paymentId)) throw exception(FUND_REFUND_ALLOCATION_DUPLICATE);
            if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) throw exception(FUND_PARAM_INVALID);
            FundPaymentDO p = paymentMapper.selectByIdAndTenant(paymentId, support.loginTenantId());
            if (p == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            if (applicationId != null && !Objects.equals(p.getApplicationId(), applicationId)) {
                throw exception(FUND_REFUND_APPLICATION_MISMATCH);
            }
            String src = FundSupport.str(a.get("sourceType"));
            if (src == null || !src.equals(p.getSourceType())) throw exception(FUND_REFUND_SOURCE_MISMATCH);
            pays.add(p);
            if (p.getApplicationId() != null) appIds.add(p.getApplicationId());
        }
        // 锁序：application ASC → payment ASC（按 paymentId 升序）
        for (Long id : appIds) applicationMapper.selectByIdForUpdate(id);
        Map<Long, FundPaymentDO> locked = new TreeMap<>();
        for (Long pid : new TreeSet<>(seen)) {
            FundPaymentDO lp = paymentMapper.selectByIdForUpdate(pid, support.loginTenantId());
            if (lp == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
            locked.put(pid, lp);
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Map<String, Object> a : allocs) {
            Long pid = FundSupport.lng(a.get("paymentId"));
            BigDecimal amt = FundSupport.scale(FundSupport.dec(a.get("amount")));
            FundPaymentDO lp = locked.get(pid);
            BigDecimal net = ledgerService.netOf(lp);
            if (amt.compareTo(net) > 0) throw exception(FUND_REFUND_EXCEEDS_REMAINING);
            sum = sum.add(amt);
        }
        if (sum.compareTo(total) != 0) throw exception(FUND_REFUND_TOTAL_MISMATCH);

        FundRefundDO r = FundRefundDO.builder().tenantId(support.loginTenantId()).refundNo("TMP").applicationId(applicationId)
                .refundDate(refundDate).totalAmount(total).reason(reason)
                .remark(FundSupport.str(body.get("remark"))).build();
        refundMapper.insert(r);
        r.setRefundNo("RF" + r.getId());
        refundMapper.updateById(r);

        for (Map<String, Object> a : allocs) {
            Long pid = FundSupport.lng(a.get("paymentId"));
            FundPaymentDO lp = locked.get(pid);
            BigDecimal amt = FundSupport.scale(FundSupport.dec(a.get("amount")));
            BigDecimal netOld = ledgerService.netOf(lp);
            BigDecimal c = ledgerService.cOf(lp);
            BigDecimal f = ledgerService.fOf(lp);
            BigDecimal uOld = FundSupport.maxZero(netOld.subtract(c));
            BigDecimal netNew = FundSupport.maxZero(netOld.subtract(amt));
            BigDecimal uNew = FundSupport.maxZero(netNew.subtract(c));
            BigDecimal rOld = FundSupport.maxZero(c.subtract(netOld));
            BigDecimal rNew = FundSupport.maxZero(c.subtract(netNew));
            BigDecimal dOld = FundSupport.maxZero(f.subtract(uOld));
            BigDecimal dNew = FundSupport.maxZero(f.subtract(uNew));
            BigDecimal createdReceivable = FundSupport.maxZero(rNew.subtract(rOld));
            BigDecimal createdConflict = FundSupport.maxZero(dNew.subtract(dOld));

            FundRefundItemDO item = FundRefundItemDO.builder()
                    .tenantId(support.loginTenantId())
                    .refundId(r.getId()).paymentId(lp.getId()).purchaseId(lp.getPurchaseId())
                    .applicationId(lp.getApplicationId()).sourceType(lp.getSourceType())
                    .payerUserId(lp.getPayerUserId()).payerName(lp.getPayerName())
                    .amount(amt).build();
            refundItemMapper.insert(item);
            if (r.getApplicationId() == null) { r.setApplicationId(lp.getApplicationId()); refundMapper.updateById(r); }

            if (createdReceivable.compareTo(BigDecimal.ZERO) > 0) {
                reconciliationMapper.insert(FundReconciliationDO.builder().tenantId(support.loginTenantId())
                        .type("RECEIVABLE").applicationId(lp.getApplicationId()).paymentId(lp.getId())
                        .refundId(r.getId()).refundItemId(item.getId()).amount(createdReceivable)
                        .status("OPEN").reason("退款大于未结归还额，形成应收").createdBy(uid)
                        .createdByName(support.loginName()).build());
            }
            if (createdConflict.compareTo(BigDecimal.ZERO) > 0) {
                createConflictRecords(lp, r, item, dOld, dNew, createdConflict, uid);
            }
            support.appendLedger(FundLedgerDO.builder().bizType("REFUND_REGISTERED")
                    .applicationId(lp.getApplicationId()).purchaseId(lp.getPurchaseId()).paymentId(lp.getId())
                    .refundId(r.getId()).refundItemId(item.getId()).amount(amt).reason(reason));
        }
        support.linkVouchers(voucherIds, "REFUND", r.getId(), r.getApplicationId());
        return getRefundVO(r.getId());
    }

    private void createConflictRecords(FundPaymentDO pay, FundRefundDO r, FundRefundItemDO item,
                                       BigDecimal dOld, BigDecimal dNew, BigDecimal createdConflict, Long uid) {
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                .eq(FundRepaymentItemDO::getPaymentId, pay.getId())
                .orderByAsc(FundRepaymentItemDO::getRepaymentId).orderByAsc(FundRepaymentItemDO::getId));
        // A1 §4.1：退款前后两轮 FIFO 分摊逐 item 求差（单调不减），按 repayment_id 分组生成 REFUND_CONFLICT。
        Map<Long, BigDecimal> oldByItem = FundConflicts.conflictsByItem(items, dOld);
        Map<Long, BigDecimal> newByItem = FundConflicts.conflictsByItem(items, dNew);
        Map<Long, BigDecimal> byRep = new LinkedHashMap<>();
        BigDecimal total = BigDecimal.ZERO;
        for (FundRepaymentItemDO it : items) {
            BigDecimal diff = newByItem.getOrDefault(it.getId(), BigDecimal.ZERO)
                    .subtract(oldByItem.getOrDefault(it.getId(), BigDecimal.ZERO));
            if (diff.compareTo(BigDecimal.ZERO) > 0) {
                byRep.merge(it.getRepaymentId(), diff, BigDecimal::add);
                total = total.add(diff);
            }
        }
        if (total.compareTo(createdConflict) != 0) {
            throw new IllegalStateException("conflict allocation mismatch: total=" + total + ", created=" + createdConflict);
        }
        for (Map.Entry<Long, BigDecimal> e : byRep.entrySet()) {
            BigDecimal amt = e.getValue();
            if (amt.compareTo(BigDecimal.ZERO) <= 0) continue;
            reconciliationMapper.insert(FundReconciliationDO.builder().tenantId(support.loginTenantId())
                    .type("REFUND_CONFLICT").applicationId(pay.getApplicationId()).paymentId(pay.getId())
                    .repaymentId(e.getKey()).refundId(r.getId()).refundItemId(item.getId()).amount(amt)
                    .status("OPEN").reason("退款后归还冻结形成冲突").createdBy(uid).createdByName(support.loginName()).build());
        }
    }

    // ==================== 退款查询 ====================

    @Transactional(readOnly = true)
    public Map<String, Object> getRefund(Long id) {
        support.requirePerm(FundConstants.PERM_REFUND_QUERY);
        FundRefundDO r = refundMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (r == null) throw exception(FUND_REFUND_NOT_EXISTS);
        return getRefundVO(id);
    }

    public Map<String, Object> getRefundVO(Long id) {
        FundRefundDO r = refundMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (r == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("refundId", r.getId());
        m.put("refundNo", r.getRefundNo());
        m.put("applicationId", r.getApplicationId());
        m.put("refundDate", r.getRefundDate() == null ? null : r.getRefundDate().toString());
        m.put("totalAmount", FundSupport.money(r.getTotalAmount()));
        m.put("reason", r.getReason());
        m.put("remark", r.getRemark());
        m.put("voucherFileIds", support.voucherIdsOf("REFUND", r.getId()));
        m.put("createdAt", r.getCreateTime() == null ? null : r.getCreateTime().toString());
        m.put("createTime", r.getCreateTime() == null ? null : r.getCreateTime().toString());
        List<FundRefundItemDO> items = refundItemMapper.selectList(new LambdaQueryWrapper<FundRefundItemDO>().eq(FundRefundItemDO::getTenantId, support.loginTenantId())
                .eq(FundRefundItemDO::getRefundId, id).orderByAsc(FundRefundItemDO::getId));
        List<Map<String, Object>> allocs = new ArrayList<>();
        Set<Long> recIds = new LinkedHashSet<>();
        BigDecimal receivables = BigDecimal.ZERO, conflicts = BigDecimal.ZERO;
        BigDecimal totalAppreciated = BigDecimal.ZERO;
        for (FundRefundItemDO it : items) {
            FundPaymentDO pay = paymentMapper.selectByIdAndTenant(it.getPaymentId(), support.loginTenantId());
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", it.getId());
            a.put("refundItemId", it.getId());
            a.put("paymentId", it.getPaymentId());
            a.put("purchaseId", it.getPurchaseId());
            a.put("applicationId", it.getApplicationId());
            a.put("sourceType", it.getSourceType());
            a.put("payerUserId", it.getPayerUserId());
            a.put("payerName", it.getPayerName());
            BigDecimal eff = FundSupport.maxZero(FundSupport.nz(it.getAmount()).subtract(FundSupport.nz(it.getReversedAmount())));
            a.put("amount", FundSupport.money(it.getAmount()));
            a.put("effectiveAmount", FundSupport.money(eff));
            a.put("reversedAmount", FundSupport.money(it.getReversedAmount()));
            BigDecimal net = pay == null ? BigDecimal.ZERO : ledgerService.netOf(pay);
            BigDecimal c = pay == null ? BigDecimal.ZERO : ledgerService.cOf(pay);
            BigDecimal f = pay == null ? BigDecimal.ZERO : ledgerService.fOf(pay);
            BigDecimal netBefore = net.add(eff);
            BigDecimal uBefore = FundSupport.maxZero(netBefore.subtract(c));
            BigDecimal uAfter = FundSupport.maxZero(net.subtract(c));
            BigDecimal applied = FundSupport.maxZero(uBefore.subtract(uAfter));
            BigDecimal createdR = FundSupport.maxZero(c.subtract(net)).subtract(FundSupport.maxZero(c.subtract(netBefore)));
            BigDecimal createdC = FundSupport.maxZero(f.subtract(uAfter)).subtract(FundSupport.maxZero(f.subtract(uBefore)));
            a.put("appliedToOutstanding", FundSupport.money(applied));
            a.put("createdReceivableAmount", FundSupport.money(FundSupport.maxZero(createdR)));
            a.put("createdConflictAmount", FundSupport.money(FundSupport.maxZero(createdC)));
            List<FundReconciliationDO> recs = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>().eq(FundReconciliationDO::getTenantId, support.loginTenantId())
                    .eq(FundReconciliationDO::getRefundItemId, it.getId()).orderByAsc(FundReconciliationDO::getId));
            List<Long> ids = new ArrayList<>();
            for (FundReconciliationDO rec : recs) { ids.add(rec.getId()); recIds.add(rec.getId()); }
            a.put("reconciliationIds", ids);
            a.put("reconciliationId", ids.isEmpty() ? null : ids.get(0));
            allocs.add(a);
            receivables = receivables.add(FundSupport.maxZero(createdR));
            conflicts = conflicts.add(FundSupport.maxZero(createdC));
            totalAppreciated = totalAppreciated.add(applied);
        }
        m.put("allocations", allocs);
        // A1 §6.5：receivables 为 ReconciliationVO[]（本退款产生的对账记录，含应收与退款冲突）
        List<Map<String, Object>> receivableVOs = new ArrayList<>();
        List<FundReconciliationDO> recRows = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>().eq(FundReconciliationDO::getTenantId, support.loginTenantId())
                .eq(FundReconciliationDO::getRefundId, id).orderByAsc(FundReconciliationDO::getId));
        for (FundReconciliationDO rec : recRows) receivableVOs.add(reconcileVO(rec));
        m.put("receivables", receivableVOs);
        m.put("receivableAmount", FundSupport.money(receivables));
        m.put("conflicts", FundSupport.money(conflicts));
        m.put("appliedToOutstanding", FundSupport.money(totalAppreciated));
        m.put("reconciliationIds", new ArrayList<>(recIds));
        return m;
    }

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> refundPage(Map<String, Object> q, Integer pageNo, Integer pageSize) {
        support.requirePerm(FundConstants.PERM_REFUND_QUERY);
        int pn = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int ps = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        LambdaQueryWrapper<FundRefundDO> w = new LambdaQueryWrapper<FundRefundDO>().eq(FundRefundDO::getTenantId, support.loginTenantId());
        if (q.get("applicationId") != null) w.eq(FundRefundDO::getApplicationId, FundSupport.lng(q.get("applicationId")));
        if (q.get("paymentId") != null) {
            // 通过明细过滤
            List<FundRefundItemDO> items = refundItemMapper.selectList(new LambdaQueryWrapper<FundRefundItemDO>().eq(FundRefundItemDO::getTenantId, support.loginTenantId())
                    .eq(FundRefundItemDO::getPaymentId, FundSupport.lng(q.get("paymentId"))));
            List<Long> ids = new ArrayList<>();
            for (FundRefundItemDO it : items) ids.add(it.getRefundId());
            if (ids.isEmpty()) return new PageResult<>(new ArrayList<>(), 0L);
            w.in(FundRefundDO::getId, ids);
        }
        w.orderByDesc(FundRefundDO::getId);
        Page<FundRefundDO> p = refundMapper.selectPage(new Page<>(pn, ps), w);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FundRefundDO r : p.getRecords()) rows.add(getRefundVO(r.getId()));
        return new PageResult<>(rows, p.getTotal());
    }

    // ==================== 对账查询 ====================

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> reconcilePage(Map<String, Object> q, Integer pageNo, Integer pageSize) {
        support.requirePerm(FundConstants.PERM_RECONCILE_QUERY);
        int pn = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int ps = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        LambdaQueryWrapper<FundReconciliationDO> w = new LambdaQueryWrapper<FundReconciliationDO>().eq(FundReconciliationDO::getTenantId, support.loginTenantId());
        if (q.get("applicationId") != null) w.eq(FundReconciliationDO::getApplicationId, FundSupport.lng(q.get("applicationId")));
        if (q.get("paymentId") != null) w.eq(FundReconciliationDO::getPaymentId, FundSupport.lng(q.get("paymentId")));
        if (q.get("repaymentId") != null) w.eq(FundReconciliationDO::getRepaymentId, FundSupport.lng(q.get("repaymentId")));
        if (q.get("status") != null) w.eq(FundReconciliationDO::getStatus, FundSupport.str(q.get("status")));
        if (q.get("type") != null) w.eq(FundReconciliationDO::getType, FundSupport.str(q.get("type")));
        w.orderByDesc(FundReconciliationDO::getId);
        Page<FundReconciliationDO> p = reconciliationMapper.selectPage(new Page<>(pn, ps), w);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FundReconciliationDO r : p.getRecords()) rows.add(reconcileVO(r));
        return new PageResult<>(rows, p.getTotal());
    }

    private Map<String, Object> reconcileVO(FundReconciliationDO r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("type", r.getType());
        m.put("applicationId", r.getApplicationId());
        m.put("paymentId", r.getPaymentId());
        m.put("repaymentId", r.getRepaymentId());
        m.put("refundId", r.getRefundId());
        m.put("refundItemId", r.getRefundItemId());
        m.put("amount", FundSupport.money(r.getAmount()));
        m.put("status", r.getStatus());
        m.put("reason", r.getReason());
        m.put("resolution", r.getResolution());
        m.put("resolutionReason", r.getResolutionReason());
        m.put("createdBy", r.getCreatedBy());
        m.put("createdByName", r.getCreatedByName());
        m.put("resolvedBy", r.getResolvedBy());
        m.put("resolvedByName", r.getResolvedByName());
        m.put("resolveTime", r.getResolveTime() == null ? null : r.getResolveTime().toString());
        m.put("createdAt", r.getCreateTime() == null ? null : r.getCreateTime().toString());
        return m;
    }

    // ==================== 对账处理 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> resolve(Map<String, Object> body) {
        Long uid = support.loginUserId();
        support.requirePerm(FundConstants.PERM_RECONCILE_RESOLVE);
        String key = FundSupport.str(body.get("idempotencyKey"));
        if (key == null || key.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.remove("idempotencyKey");
        return support.execute("RECONCILE_RESOLVE", key, payload, "RECONCILE",
                id -> reconcileVO(reconciliationMapper.selectByIdAndTenant(id, support.loginTenantId())),
                v -> FundSupport.lng(v.get("id")), () -> doResolve(body, uid));
    }

    private Map<String, Object> doResolve(Map<String, Object> body, Long uid) {
        Long id = FundSupport.lng(body.get("id"));
        String action = FundSupport.str(body.get("action"));
        String reason = FundSupport.str(body.get("reason"));
        List<Long> evidence = FundSupport.longs(body.get("evidenceFileIds"));
        if (id == null) throw exception(FUND_PARAM_INVALID);
        if (!"CONFIRM".equals(action) && !"CANCEL".equals(action)) throw exception(FUND_RECONCILE_ACTION_INVALID);
        if (reason == null || reason.isBlank()) throw exception(FUND_RECONCILE_REASON_REQUIRED);
        FundReconciliationDO rec = reconciliationMapper.selectByIdAndTenant(id, support.loginTenantId());
        if (rec == null) throw exception(FUND_RECONCILE_NOT_EXISTS);
        if (!"OPEN".equals(rec.getStatus())) throw exception(FUND_RECONCILE_NOT_OPEN);

        FundPaymentDO pay = rec.getPaymentId() == null ? null : paymentMapper.selectByIdAndTenant(rec.getPaymentId(), support.loginTenantId());
        // 锁序：application → payment → repayment header（仅 rec.repaymentId）→ item（CANCEL 时）→ reconciliation
        if (pay != null && pay.getApplicationId() != null) applicationMapper.selectByIdForUpdate(pay.getApplicationId());
        if (pay != null) pay = paymentMapper.selectByIdForUpdate(pay.getId(), support.loginTenantId());
        FundRepaymentDO lockedHeader = null;
        List<FundRepaymentItemDO> lockedItems = new ArrayList<>();
        boolean refundConflict = "REFUND_CONFLICT".equals(rec.getType());
        boolean cancel = "CANCEL".equals(action);
        if (refundConflict && rec.getRepaymentId() != null) {
            lockedHeader = repaymentMapper.selectByIdForUpdate(rec.getRepaymentId(), support.loginTenantId());
            if (cancel) {
                // header → item：按 paymentId 升序逐条 FOR UPDATE 重读（仅该 header 的 items）
                List<FundRepaymentItemDO> rows = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                        .eq(FundRepaymentItemDO::getRepaymentId, rec.getRepaymentId())
                        .orderByAsc(FundRepaymentItemDO::getPaymentId).orderByAsc(FundRepaymentItemDO::getId));
                for (FundRepaymentItemDO it : rows) {
                    FundRepaymentItemDO locked = repaymentItemMapper.selectByIdForUpdate(it.getId(), support.loginTenantId());
                    if (locked != null) lockedItems.add(locked);
                }
            }
        }
        rec = reconciliationMapper.selectByIdForUpdate(id, support.loginTenantId());
        if (rec == null) throw exception(FUND_RECONCILE_NOT_EXISTS);
        if (!"OPEN".equals(rec.getStatus())) throw exception(FUND_RECONCILE_NOT_OPEN);

        if ("RECEIVABLE".equals(rec.getType())) {
            rec.setStatus("RESOLVED");
            rec.setResolution(action);
            rec.setResolutionReason(reason);
            rec.setResolvedBy(uid);
            rec.setResolvedByName(support.loginName());
            rec.setResolveTime(LocalDateTime.now());
            reconciliationMapper.updateById(rec);
            FundLedgerDO e = support.appendLedger(FundLedgerDO.builder().bizType("RECONCILE_RESOLVED")
                    .applicationId(rec.getApplicationId()).paymentId(rec.getPaymentId())
                    .refundId(rec.getRefundId()).refundItemId(rec.getRefundItemId())
                    .amount(BigDecimal.ZERO).reason(reason));
            support.linkVouchers(evidence, "RECONCILE", rec.getId(), rec.getApplicationId());
            return reconcileVO(rec);
        }
        // REFUND_CONFLICT
        if ("CONFIRM".equals(action)) {
            rec.setStatus("RESOLVED");
            rec.setResolution("CONFIRM");
            rec.setResolutionReason(reason);
            rec.setResolvedBy(uid);
            rec.setResolvedByName(support.loginName());
            rec.setResolveTime(LocalDateTime.now());
            reconciliationMapper.updateById(rec);
            support.appendLedger(FundLedgerDO.builder().bizType("RECONCILE_RESOLVED")
                    .applicationId(rec.getApplicationId()).paymentId(rec.getPaymentId())
                    .repaymentId(rec.getRepaymentId())
                    .refundId(rec.getRefundId()).refundItemId(rec.getRefundItemId())
                    .amount(BigDecimal.ZERO).reason(reason));
            support.linkVouchers(evidence, "RECONCILE", rec.getId(), rec.getApplicationId());
            return reconcileVO(rec);
        }
        // CANCEL：仅在该 rec.repaymentId 的 open items 内按 §4.1 FIFO 计算当前冲突份额并释放
        if (pay == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
        BigDecimal net = ledgerService.netOf(pay);
        BigDecimal c = ledgerService.cOf(pay);
        BigDecimal u = FundSupport.maxZero(net.subtract(c));
        BigDecimal f = ledgerService.fOf(pay);
        BigDecimal d = FundSupport.maxZero(f.subtract(u));
        List<FundRepaymentItemDO> allItems = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                .eq(FundRepaymentItemDO::getPaymentId, pay.getId())
                .orderByAsc(FundRepaymentItemDO::getRepaymentId).orderByAsc(FundRepaymentItemDO::getId));
        Map<Long, BigDecimal> conflicts = FundConflicts.conflictsByItem(allItems, d);
        BigDecimal need = FundSupport.nz(rec.getAmount());
        BigDecimal totalConflict = BigDecimal.ZERO;
        for (FundRepaymentItemDO it : lockedItems) {
            BigDecimal conf = conflicts.getOrDefault(it.getId(), BigDecimal.ZERO).min(FundConflicts.openOf(it));
            if (conf.compareTo(BigDecimal.ZERO) > 0) totalConflict = totalConflict.add(conf);
        }
        if (totalConflict.compareTo(need) < 0) throw exception(FUND_RECONCILE_AMOUNT_CONFLICT);
        BigDecimal released = BigDecimal.ZERO;
        for (FundRepaymentItemDO it : FundConflicts.sorted(lockedItems)) {
            if (released.compareTo(need) >= 0) break;
            BigDecimal conf = conflicts.getOrDefault(it.getId(), BigDecimal.ZERO).min(FundConflicts.openOf(it));
            if (conf.compareTo(BigDecimal.ZERO) <= 0) continue;
            BigDecimal take = conf.min(need.subtract(released));
            it.setVoidedAmount(FundSupport.nz(it.getVoidedAmount()).add(take));
            repaymentItemMapper.updateById(it);
            released = released.add(take);
            support.appendLedger(FundLedgerDO.builder().bizType("RECONCILE_RESOLVED")
                    .applicationId(rec.getApplicationId()).paymentId(rec.getPaymentId())
                    .repaymentId(it.getRepaymentId()).repaymentItemId(it.getId())
                    .refundId(rec.getRefundId()).refundItemId(rec.getRefundItemId())
                    .amount(take).reason(reason));
        }
        // 重算该 header 状态
        FundRepaymentDO h = lockedHeader != null ? lockedHeader
                : (rec.getRepaymentId() == null ? null : repaymentMapper.selectByIdForUpdate(rec.getRepaymentId(), support.loginTenantId()));
        if (h != null) {
            List<FundRepaymentItemDO> all = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                    .eq(FundRepaymentItemDO::getRepaymentId, h.getId()));
            boolean allConfirmed = true;
            boolean anyConfirmed = false;
            BigDecimal openSum = BigDecimal.ZERO;
            for (FundRepaymentItemDO it : all) {
                BigDecimal confirmed = FundSupport.nz(it.getConfirmedAmount());
                BigDecimal eff = FundSupport.maxZero(confirmed.subtract(FundSupport.nz(it.getReversedAmount())));
                BigDecimal o = FundSupport.maxZero(FundSupport.nz(it.getAmount()).subtract(confirmed)
                        .add(FundSupport.nz(it.getReversedAmount())).subtract(FundSupport.nz(it.getVoidedAmount())));
                openSum = openSum.add(o);
                if (eff.compareTo(FundSupport.nz(it.getAmount())) < 0) allConfirmed = false;
                if (eff.compareTo(BigDecimal.ZERO) > 0) anyConfirmed = true;
            }
            if (allConfirmed) h.setStatus("CONFIRMED");
            else if (openSum.compareTo(BigDecimal.ZERO) <= 0) h.setStatus("VOIDED");
            else if (anyConfirmed) h.setStatus("PARTIAL_CONFIRM");
            else if ("OBJECTED".equals(h.getStatus())) h.setStatus("OBJECTED");
            else h.setStatus("PENDING_CONFIRM");
            repaymentMapper.updateById(h);
        }
        rec.setStatus("RESOLVED");
        rec.setResolution("CANCEL");
        rec.setResolutionReason(reason);
        rec.setResolvedBy(uid);
        rec.setResolvedByName(support.loginName());
        rec.setResolveTime(LocalDateTime.now());
        reconciliationMapper.updateById(rec);
        support.linkVouchers(evidence, "RECONCILE", rec.getId(), rec.getApplicationId());
        return reconcileVO(rec);
    }

    // ==================== 自检 ====================

    @Transactional(readOnly = true)
    public Map<String, Object> check(Long applicationId) {
        support.requirePerm(FundConstants.PERM_RECONCILE_QUERY);
        if (applicationId == null) throw exception(FUND_PARAM_INVALID);
        List<FundPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapper<FundPaymentDO>().eq(FundPaymentDO::getTenantId, support.loginTenantId())
                .eq(FundPaymentDO::getApplicationId, applicationId));
        List<Map<String, Object>> violations = new ArrayList<>();
        int checked = 0;
        for (FundPaymentDO p : pays) {
            checked++;
            BigDecimal amount = FundSupport.nz(p.getAmount());
            BigDecimal reversed = FundSupport.nz(p.getReversedAmount());
            BigDecimal eff = FundSupport.maxZero(amount.subtract(reversed));
            BigDecimal rf = FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(p.getId(), support.loginTenantId()));
            BigDecimal c = ledgerService.cOf(p);
            BigDecimal f = ledgerService.fOf(p);
            BigDecimal net = FundSupport.maxZero(eff.subtract(rf));
            BigDecimal u = FundSupport.maxZero(net.subtract(c));
            BigDecimal d = FundSupport.maxZero(f.subtract(u));
            BigDecimal r0 = FundSupport.maxZero(c.subtract(net));
            BigDecimal t = ledgerService.tOf(p);
            BigDecimal inFlight = ledgerService.inFlightOf(p);
            if (rf.add(reversed).compareTo(amount) > 0) {
                violations.add(v(p.getId(), "REFUND_PLUS_REVERSED_EXCEEDS_AMOUNT", "退款有效额+支付冲销额超过支付金额"));
            }
            if (t.add(inFlight).compareTo(r0) > 0) {
                violations.add(v(p.getId(), "RECEIVABLE_RETURN_EXCEEDS_R0", "T+inFlight 超过 R0"));
            }
            if (f.compareTo(f.min(u).add(d)) != 0) {
                violations.add(v(p.getId(), "OPEN_NE_EQ_PENDING_PLUS_DISPUTED", "F != min(F,U) + D"));
            }
            if (c.compareTo(BigDecimal.ZERO) < 0 || rf.compareTo(BigDecimal.ZERO) < 0 || reversed.compareTo(BigDecimal.ZERO) < 0) {
                violations.add(v(p.getId(), "NEGATIVE_AMOUNT", "存在负金额"));
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", violations.isEmpty());
        m.put("checkedCount", checked);
        m.put("violations", violations);
        return m;
    }

    private Map<String, Object> v(Long paymentId, String code, String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paymentId", paymentId);
        m.put("code", code);
        m.put("detail", detail);
        return m;
    }

    private LocalDate parseDate(Object v) {
        if (v == null) return null;
        try { return LocalDate.parse(String.valueOf(v).trim()); } catch (Exception e) { return null; }
    }
}
