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
import java.math.RoundingMode;
import java.util.*;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/** 资金流水查询与冲销（ledger/page、ledger/reverse）。 */
@Service
public class FundLedgerService {

    @Resource private FundSupport support;
    @Resource private FundLedgerMapper ledgerMapper;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundRefundMapper refundMapper;
    @Resource private FundRefundItemMapper refundItemMapper;
    @Resource private FundRepaymentMapper repaymentMapper;
    @Resource private FundRepaymentItemMapper repaymentItemMapper;
    @Resource private FundReceivableReturnMapper returnMapper;
    @Resource private FundReceivableReturnItemMapper returnItemMapper;
    @Resource private FundReconciliationMapper reconciliationMapper;
    @Resource private FundQueryMapper queryMapper;
    @Resource private ProcurementApplicationMapper applicationMapper;
    @Resource private FundVoucherMapper voucherMapper;

    // ==================== 页面查询 ====================

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> page(Map<String, Object> q, Integer pageNo, Integer pageSize) {
        support.requirePerm(FundConstants.PERM_LEDGER_QUERY);
        int pn = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int ps = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 100);
        LambdaQueryWrapper<FundLedgerDO> w = new LambdaQueryWrapper<FundLedgerDO>().eq(FundLedgerDO::getTenantId, support.loginTenantId());
        if (q.get("applicationId") != null) w.eq(FundLedgerDO::getApplicationId, FundSupport.lng(q.get("applicationId")));
        if (q.get("paymentId") != null) w.eq(FundLedgerDO::getPaymentId, FundSupport.lng(q.get("paymentId")));
        if (q.get("repaymentId") != null) w.eq(FundLedgerDO::getRepaymentId, FundSupport.lng(q.get("repaymentId")));
        if (q.get("refundId") != null) w.eq(FundLedgerDO::getRefundId, FundSupport.lng(q.get("refundId")));
        if (q.get("bizType") != null) w.eq(FundLedgerDO::getBizType, FundSupport.str(q.get("bizType")));
        w.orderByDesc(FundLedgerDO::getOperateTime).orderByDesc(FundLedgerDO::getId);
        Page<FundLedgerDO> p = ledgerMapper.selectPage(new Page<>(pn, ps), w);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (FundLedgerDO e : p.getRecords()) rows.add(vo(e));
        return new PageResult<>(rows, p.getTotal());
    }

    public Map<String, Object> vo(FundLedgerDO e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("bizType", e.getBizType());
        m.put("applicationId", e.getApplicationId());
        m.put("purchaseId", e.getPurchaseId());
        m.put("paymentId", e.getPaymentId());
        m.put("repaymentId", e.getRepaymentId());
        m.put("repaymentItemId", e.getRepaymentItemId());
        m.put("refundId", e.getRefundId());
        m.put("refundItemId", e.getRefundItemId());
        m.put("receivableReturnId", e.getReceivableReturnId());
        m.put("receivableReturnItemId", e.getReceivableReturnItemId());
        if ("REVERSAL".equals(e.getBizType())) {
            m.put("originalEntryId", e.getOriginalEntryId());
            m.put("reversalOfId", e.getReversalOfId());
            m.put("reversedAmount", FundSupport.money(e.getReversedAmount()));
        } else {
            m.put("originalEntryId", e.getId());
            m.put("reversalOfId", null);
            m.put("reversedAmount", FundSupport.money(queryMapper.sumReversedOfEntry(e.getId(), support.loginTenantId())));
        }
        m.put("operatorId", e.getOperatorId());
        m.put("operatorName", e.getOperatorName());
        m.put("operateTime", e.getOperateTime() == null ? null : e.getOperateTime().toString());
        m.put("amount", FundSupport.money(e.getAmount()));
        m.put("reason", e.getReason());
        m.put("voucherFileIds", support.voucherIds(e.getVoucherIds()));
        m.put("result", e.getResult());
        return m;
    }

    // ==================== 冲销 ====================

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public Map<String, Object> reverse(Map<String, Object> body) {
        Long uid = support.loginUserId();
        support.requirePerm(FundConstants.PERM_LEDGER_REVERSE);
        String key = FundSupport.str(body.get("idempotencyKey"));
        if (key == null || key.isBlank()) throw exception(FUND_IDEMPOTENCY_KEY_REQUIRED);
        Map<String, Object> payload = new LinkedHashMap<>(body);
        payload.remove("idempotencyKey");
        return support.execute("LEDGER_REVERSE", key, payload, "LEDGER", id -> vo(ledgerMapper.selectByIdAndTenant(id, support.loginTenantId())),
                v -> FundSupport.lng(v.get("id")), () -> doReverse(body, uid));
    }

    private Map<String, Object> doReverse(Map<String, Object> body, Long uid) {
        Long entryId = FundSupport.lng(body.get("entryId"));
        BigDecimal amount = FundSupport.dec(body.get("amount"));
        String reason = FundSupport.str(body.get("reason"));
        List<Long> voucherIds = FundSupport.longs(body.get("voucherFileIds"));
        if (entryId == null) throw exception(FUND_PARAM_INVALID);
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || amount.stripTrailingZeros().scale() > 2) {
            throw exception(FUND_PARAM_INVALID);
        }
        amount = FundSupport.scale(amount);
        if (reason == null || reason.isBlank()) throw exception(FUND_LEDGER_REASON_REQUIRED);
        FundLedgerDO entry = ledgerMapper.selectByIdAndTenant(entryId, support.loginTenantId());
        if (entry == null || !"SUCCESS".equals(entry.getResult())) throw exception(FUND_LEDGER_NOT_EXISTS);
        String biz = entry.getBizType();
        if (!Set.of("REFUND_REGISTERED", "REPAYMENT_CONFIRMED", "PAYMENT_REGISTERED", "RECEIVABLE_RETURN_CONFIRMED").contains(biz)) {
            throw exception(FUND_LEDGER_REVERSE_UNSUPPORTED);
        }

        // 解析目标对象
        FundRefundItemDO refundItem = null;
        FundRepaymentItemDO repaymentItem = null;
        FundReceivableReturnItemDO returnItem = null;
        FundPaymentDO payment = null;
        if ("REFUND_REGISTERED".equals(biz)) {
            refundItem = refundItemMapper.selectByIdAndTenant(entry.getRefundItemId(), support.loginTenantId());
            if (refundItem == null) throw exception(FUND_LEDGER_NOT_EXISTS);
            payment = paymentMapper.selectByIdAndTenant(refundItem.getPaymentId(), support.loginTenantId());
        } else if ("REPAYMENT_CONFIRMED".equals(biz)) {
            repaymentItem = repaymentItemMapper.selectByIdAndTenant(entry.getRepaymentItemId(), support.loginTenantId());
            if (repaymentItem == null) throw exception(FUND_LEDGER_NOT_EXISTS);
            payment = paymentMapper.selectByIdAndTenant(repaymentItem.getPaymentId(), support.loginTenantId());
        } else if ("PAYMENT_REGISTERED".equals(biz)) {
            payment = paymentMapper.selectByIdAndTenant(entry.getPaymentId(), support.loginTenantId());
        } else {
            returnItem = returnItemMapper.selectByIdAndTenant(entry.getReceivableReturnItemId(), support.loginTenantId());
            if (returnItem == null) throw exception(FUND_LEDGER_NOT_EXISTS);
            payment = paymentMapper.selectByIdAndTenant(returnItem.getPaymentId(), support.loginTenantId());
        }
        if (payment == null) throw exception(FUND_PAYMENT_NOT_EXISTS);

        // 锁序：application → payment → refund/repayment/return header ASC → item → entry
        if (payment.getApplicationId() != null) applicationMapper.selectByIdForUpdate(payment.getApplicationId());
        FundPaymentDO lp = paymentMapper.selectByIdForUpdate(payment.getId(), support.loginTenantId());
        if (lp == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
        if (refundItem != null) {
            if (refundItem.getRefundId() != null) refundMapper.selectByIdForUpdate(refundItem.getRefundId(), support.loginTenantId());
            refundItem = refundItemMapper.selectByIdForUpdate(refundItem.getId(), support.loginTenantId());
            if (refundItem == null) throw exception(FUND_LEDGER_NOT_EXISTS);
        }
        FundRepaymentDO repayment = null;
        FundReceivableReturnDO ret = null;
        if (repaymentItem != null) {
            repayment = repaymentMapper.selectByIdForUpdate(repaymentItem.getRepaymentId(), support.loginTenantId());
            if (repayment == null) throw exception(FUND_REPAYMENT_NOT_EXISTS);
            if ("OBJECTED".equals(repayment.getStatus()) || "VOIDED".equals(repayment.getStatus())) {
                throw exception(FUND_REPAYMENT_STATUS_CONFLICT);
            }
            repaymentItem = repaymentItemMapper.selectByIdForUpdate(repaymentItem.getId(), support.loginTenantId());
        }
        if (returnItem != null) {
            ret = returnMapper.selectByIdForUpdate(returnItem.getReturnId(), support.loginTenantId());
            if (ret == null) throw exception(FUND_RECEIVABLE_RETURN_NOT_EXISTS);
            if ("PENDING_CONFIRM".equals(ret.getStatus()) || "VOIDED".equals(ret.getStatus())) {
                throw exception(FUND_RECEIVABLE_RETURN_STATUS_CONFLICT);
            }
            returnItem = returnItemMapper.selectByIdForUpdate(returnItem.getId(), support.loginTenantId());
        }
        // 锁定原流水并取最新已冲销累计（READ_COMMITTED 下读取最新已提交，且支付锁已串行同 payment 的冲销）
        FundLedgerDO lockedEntry = ledgerMapper.selectByIdForUpdate(entryId, support.loginTenantId());
        if (lockedEntry == null) throw exception(FUND_LEDGER_NOT_EXISTS);
        entry = lockedEntry;
        BigDecimal alreadyEntry = FundSupport.nz(queryMapper.sumReversedOfEntry(entryId, support.loginTenantId()));
        BigDecimal entryRemain = FundSupport.nz(entry.getAmount()).subtract(alreadyEntry);
        if (amount.compareTo(entryRemain) > 0) throw exception(FUND_LEDGER_REVERSE_EXCEEDS);

        if ("REFUND_REGISTERED".equals(biz)) {
            BigDecimal itemRemain = FundSupport.nz(refundItem.getAmount()).subtract(FundSupport.nz(refundItem.getReversedAmount()));
            if (amount.compareTo(itemRemain) > 0) throw exception(FUND_LEDGER_REVERSE_EXCEEDS);
            refundItem.setReversedAmount(FundSupport.nz(refundItem.getReversedAmount()).add(amount));
            refundItemMapper.updateById(refundItem);
            // 复核①：申请净占用 ≤ 批准
            Long appId = refundItem.getApplicationId() != null ? refundItem.getApplicationId() : lp.getApplicationId();
            if (appId != null) {
                BigDecimal paid = FundSupport.nz(queryMapper.sumPaymentEffectiveByApplication(appId, support.loginTenantId()));
                BigDecimal refunded = FundSupport.nz(queryMapper.sumRefundEffectiveByApplication(appId, support.loginTenantId()));
                BigDecimal approved = queryApproved(appId);
                if (approved != null && paid.subtract(refunded).compareTo(approved) > 0) {
                    throw exception(FUND_REFUND_REVERSAL_EXCEEDS_APPROVED);
                }
            }
            // 复核②：新 R0 满足 T+inFlight ≤ R0
            BigDecimal net = netOf(lp);
            BigDecimal c = cOf(lp);
            BigDecimal r0 = FundSupport.maxZero(c.subtract(net));
            BigDecimal t = tOf(lp);
            BigDecimal inFlight = inFlightOf(lp);
            if (t.add(inFlight).compareTo(r0) > 0) throw exception(FUND_RECEIVABLE_RETURN_CONFLICT);
        } else if ("REPAYMENT_CONFIRMED".equals(biz)) {
            BigDecimal eff = FundSupport.maxZero(FundSupport.nz(repaymentItem.getConfirmedAmount()).subtract(FundSupport.nz(repaymentItem.getReversedAmount())));
            if (amount.compareTo(eff) > 0) throw exception(FUND_LEDGER_REVERSE_EXCEEDS);
            repaymentItem.setReversedAmount(FundSupport.nz(repaymentItem.getReversedAmount()).add(amount));
            repaymentItemMapper.updateById(repaymentItem);
            refreshRepaymentStatus(repayment);
        } else if ("PAYMENT_REGISTERED".equals(biz)) {
            if (FundSupport.nz(lp.getReversedAmount()).compareTo(BigDecimal.ZERO) > 0) throw exception(FUND_LEDGER_REVERSE_CONFLICT);
            BigDecimal full = FundSupport.nz(lp.getAmount()).subtract(FundSupport.nz(lp.getReversedAmount()));
            if (amount.compareTo(full) != 0) throw exception(FUND_LEDGER_REVERSE_EXCEEDS);
            if (FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(lp.getId(), support.loginTenantId())).compareTo(BigDecimal.ZERO) > 0
                    || FundSupport.nz(queryMapper.sumConfirmedByPayment(lp.getId(), support.loginTenantId())).compareTo(BigDecimal.ZERO) > 0
                    || FundSupport.nz(queryMapper.sumInFlightReturnByPayment(lp.getId(), support.loginTenantId())).compareTo(BigDecimal.ZERO) > 0
                    || FundSupport.nz(queryMapper.sumReturnOpenByPayment(lp.getId(), support.loginTenantId())).compareTo(BigDecimal.ZERO) > 0
                    || FundSupport.nz(queryMapper.sumReturnConfirmedByPayment(lp.getId(), support.loginTenantId())).compareTo(BigDecimal.ZERO) > 0
                    || hasOpenReconcile(lp.getId())) {
                throw exception(FUND_LEDGER_REVERSE_CONFLICT);
            }
            // 请购单正在被归还的待确认金额（repayment item open）也属于 F 依赖
            BigDecimal openF = FundSupport.nz(queryMapper.sumOpenByPayment(lp.getId(), support.loginTenantId()));
            if (openF.compareTo(BigDecimal.ZERO) > 0) throw exception(FUND_LEDGER_REVERSE_CONFLICT);
            lp.setReversedAmount(FundSupport.nz(lp.getReversedAmount()).add(amount));
            paymentMapper.updateById(lp);
        } else { // RECEIVABLE_RETURN_CONFIRMED
            BigDecimal eff = FundSupport.maxZero(FundSupport.nz(returnItem.getConfirmedAmount()).subtract(FundSupport.nz(returnItem.getReversedAmount())));
            if (amount.compareTo(eff) > 0) throw exception(FUND_LEDGER_REVERSE_EXCEEDS);
            returnItem.setReversedAmount(FundSupport.nz(returnItem.getReversedAmount()).add(amount));
            returnItemMapper.updateById(returnItem);
            // 重算 header
            List<FundReceivableReturnItemDO> all = returnItemMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnItemDO>().eq(FundReceivableReturnItemDO::getTenantId, support.loginTenantId())
                    .eq(FundReceivableReturnItemDO::getReturnId, ret.getId()));
            boolean anyEff = false;
            for (FundReceivableReturnItemDO it : all) {
                if (FundSupport.nz(it.getConfirmedAmount()).subtract(FundSupport.nz(it.getReversedAmount())).compareTo(BigDecimal.ZERO) > 0) {
                    anyEff = true;
                    break;
                }
            }
            ret.setStatus(anyEff ? "CONFIRMED" : "REVERSED");
            returnMapper.updateById(ret);
            BigDecimal r0 = FundSupport.maxZero(cOf(lp).subtract(netOf(lp)));
            BigDecimal t = tOf(lp);
            BigDecimal inFlight = inFlightOf(lp);
            if (t.add(inFlight).compareTo(r0) > 0) throw exception(FUND_RECEIVABLE_RETURN_CONFLICT);
        }

        // 写 REVERSAL 流水
        FundLedgerDO rev = support.appendLedger(FundLedgerDO.builder()
                .bizType("REVERSAL")
                .applicationId(entry.getApplicationId()).purchaseId(entry.getPurchaseId())
                .paymentId(entry.getPaymentId())
                .repaymentId(entry.getRepaymentId()).repaymentItemId(entry.getRepaymentItemId())
                .refundId(entry.getRefundId()).refundItemId(entry.getRefundItemId())
                .receivableReturnId(entry.getReceivableReturnId()).receivableReturnItemId(entry.getReceivableReturnItemId())
                .originalEntryId(entryId).reversalOfId(entryId)
                .reversedAmount(amount).amount(amount).reason(reason));
        support.linkVouchers(voucherIds, "REVERSAL", rev.getId(), entry.getApplicationId());
        if (!voucherIds.isEmpty()) {
            rev.setVoucherIds(support.voucherIdsCsv(voucherIds));
            ledgerMapper.updateById(rev);
        }
        // 自动解决对该 payment 的 OPEN 记录
        autoResolve(lp.getId(), uid);
        return vo(rev);
    }

    private BigDecimal queryApproved(Long appId) {
        try {
            return applicationMapper.selectById(appId) == null ? null : applicationMapper.selectById(appId).getTotalAmount();
        } catch (Exception e) { return null; }
    }

    private boolean hasOpenReconcile(Long paymentId) {
        return reconciliationMapper.selectCount(new LambdaQueryWrapper<FundReconciliationDO>().eq(FundReconciliationDO::getTenantId, support.loginTenantId())
                .eq(FundReconciliationDO::getPaymentId, paymentId)
                .eq(FundReconciliationDO::getStatus, "OPEN")) > 0;
    }

    private void refreshRepaymentStatus(FundRepaymentDO h) {
        BigDecimal open = FundSupport.nz(queryMapper.sumOpenByRepayment(h.getId(), support.loginTenantId()));
        BigDecimal confirmed = FundSupport.nz(queryMapper.sumConfirmedByRepayment(h.getId(), support.loginTenantId()));
        if ("OBJECTED".equals(h.getStatus()) || "VOIDED".equals(h.getStatus())) return;
        if (open.compareTo(BigDecimal.ZERO) <= 0) h.setStatus(confirmed.compareTo(BigDecimal.ZERO) > 0 ? "CONFIRMED" : "VOIDED");
        else if (confirmed.compareTo(BigDecimal.ZERO) > 0) h.setStatus("PARTIAL_CONFIRM");
        else h.setStatus("PENDING_CONFIRM");
        repaymentMapper.updateById(h);
    }

    // ==================== 余额/对账计算（供本服务与返还/退款服务使用） ====================

    public BigDecimal netOf(FundPaymentDO pay) {
        BigDecimal eff = FundSupport.maxZero(FundSupport.nz(pay.getAmount()).subtract(FundSupport.nz(pay.getReversedAmount())));
        BigDecimal rf = FundSupport.maxZero(queryMapper.sumRefundEffectiveByPayment(pay.getId(), support.loginTenantId()));
        return FundSupport.maxZero(eff.subtract(rf));
    }

    public BigDecimal cOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumConfirmedByPayment(pay.getId(), support.loginTenantId()));
    }

    public BigDecimal r0Of(FundPaymentDO pay) {
        return FundSupport.maxZero(cOf(pay).subtract(netOf(pay)));
    }

    public BigDecimal tOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumReturnConfirmedByPayment(pay.getId(), support.loginTenantId()));
    }

    public BigDecimal inFlightOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumInFlightReturnByPayment(pay.getId(), support.loginTenantId()));
    }

    public BigDecimal fOf(FundPaymentDO pay) {
        return FundSupport.maxZero(queryMapper.sumOpenByPayment(pay.getId(), support.loginTenantId()));
    }

    public BigDecimal uOf(FundPaymentDO pay) {
        return FundSupport.maxZero(netOf(pay).subtract(cOf(pay)));
    }

    public BigDecimal dOf(FundPaymentDO pay) {
        return FundSupport.maxZero(fOf(pay).subtract(uOf(pay)));
    }

    public BigDecimal rOf(FundPaymentDO pay) {
        return FundSupport.maxZero(r0Of(pay).subtract(tOf(pay)));
    }

    /** 自动解决 OPEN 对账：RECEIVABLE 且 amount > 当前 R → RESOLVED/AUTO；REFUND_CONFLICT 且 amount > 当前 D → RESOLVED/AUTO。 */
    public void autoResolve(Long paymentId, Long uid) {
        FundPaymentDO pay = paymentMapper.selectByIdAndTenant(paymentId, support.loginTenantId());
        if (pay == null) return;
        BigDecimal r = rOf(pay);
        BigDecimal d = dOf(pay);
        List<FundReconciliationDO> opens = reconciliationMapper.selectList(new LambdaQueryWrapper<FundReconciliationDO>().eq(FundReconciliationDO::getTenantId, support.loginTenantId())
                .eq(FundReconciliationDO::getPaymentId, paymentId)
                .eq(FundReconciliationDO::getStatus, "OPEN"));
        String operatorName = null;
        if (uid != null) {
            var u = support.user(uid);
            operatorName = support.displayName(u);
        }
        for (FundReconciliationDO rec : opens) {
            boolean close = ("RECEIVABLE".equals(rec.getType()) && FundSupport.nz(rec.getAmount()).compareTo(r) > 0)
                    || ("REFUND_CONFLICT".equals(rec.getType()) && FundSupport.nz(rec.getAmount()).compareTo(d) > 0);
            if (close) {
                rec.setStatus("RESOLVED");
                rec.setResolution("AUTO");
                rec.setResolutionReason("余额变化后自动解决");
                rec.setResolvedBy(uid);
                rec.setResolvedByName(operatorName);
                rec.setResolveTime(java.time.LocalDateTime.now());
                reconciliationMapper.updateById(rec);
            }
        }
    }
}
