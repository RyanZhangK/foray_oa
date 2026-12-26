package cn.iocoder.yudao.module.foray.procurement.service.fund;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.application.ProcurementApplicationDO;
import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.*;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.application.ProcurementApplicationMapper;
import cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund.*;
import cn.iocoder.yudao.module.foray.procurement.enums.FundConstants;
import jakarta.annotation.Resource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.foray.procurement.enums.ErrorCodeConstants.*;

/**
 * 垫付查询与资金统计（期间发生额按事件，期末余额按 as-of 事件重建）。
 */
@Service
public class FundStatsService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Resource private FundSupport support;
    @Resource private FundPurchaseService purchaseService;
    @Resource private FundPaymentMapper paymentMapper;
    @Resource private FundQueryMapper queryMapper;
    @Resource private FundPurchaseMapper purchaseMapper;
    @Resource private FundRefundItemMapper refundItemMapper;
    @Resource private FundRefundMapper refundMapper;
    @Resource private FundLedgerMapper ledgerMapper;
    @Resource private FundRepaymentItemMapper repaymentItemMapper;
    @Resource private FundRepaymentMapper repaymentMapper;
    @Resource private FundReceivableReturnItemMapper returnItemMapper;
    @Resource private FundReceivableReturnMapper returnMapper;
    @Resource private ProcurementApplicationMapper applicationMapper;

    // ==================== 垫付 ====================

    @Transactional(readOnly = true)
    public Map<String, Object> mySummary() {
        Long uid = needLogin();
        List<FundPaymentDO> pays = personalPayments(uid);
        Map<String, Object> r = new LinkedHashMap<>();
        BigDecimal pendingReturn = BigDecimal.ZERO, totalPaid = BigDecimal.ZERO, refund = BigDecimal.ZERO,
                net = BigDecimal.ZERO, confirmed = BigDecimal.ZERO, pendingConfirm = BigDecimal.ZERO, disputed = BigDecimal.ZERO, receivable = BigDecimal.ZERO;
        int unsettled = 0;
        for (FundPaymentDO p : pays) {
            Map<String, Object> row = row(p);
            if (row == null) continue;
            BigDecimal eff = dec(row.get("effectiveAmount"));
            if (eff.compareTo(BigDecimal.ZERO) <= 0) continue;
            totalPaid = totalPaid.add(eff);
            refund = refund.add(dec(row.get("refundAmount")));
            net = net.add(dec(row.get("netAmount")));
            confirmed = confirmed.add(dec(row.get("confirmedReturnedAmount")));
            pendingReturn = pendingReturn.add(dec(row.get("outstandingAmount")));
            pendingConfirm = pendingConfirm.add(dec(row.get("pendingConfirmAmount")));
            disputed = disputed.add(dec(row.get("disputedAmount")));
            receivable = receivable.add(dec(row.get("receivableAmount")));
            if (dec(row.get("outstandingAmount")).compareTo(BigDecimal.ZERO) > 0) unsettled++;
        }
        // A1 §6.1（409 行）：含 OBJECTED、仅计 header pendingConfirm>0 的有效头；returnId 仅唯一时给出
        List<FundRepaymentDO> heads = pendingConfirmHeads(uid);
        r.put("pendingReturnAmount", FundSupport.money(pendingReturn));
        r.put("unsettledCount", unsettled);
        r.put("pendingConfirmCount", heads.size());
        r.put("pendingConfirmAmount", FundSupport.money(pendingConfirm));
        r.put("pendingConfirmReturnId", heads.size() == 1 ? heads.get(0).getId() : null);
        r.put("totalPaid", FundSupport.money(totalPaid));
        r.put("refundTotal", FundSupport.money(refund));
        r.put("netAdvance", FundSupport.money(net));
        r.put("confirmedReturnedAmount", FundSupport.money(confirmed));
        r.put("disputedAmount", FundSupport.money(disputed));
        r.put("receivableAmount", FundSupport.money(receivable));
        return r;
    }

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> myPage(Map<String, Object> q, Integer pageNo, Integer pageSize) {
        Long uid = needLogin();
        List<FundPaymentDO> pays = personalPayments(uid);
        return pageRows(pays, q, pageNo, pageSize);
    }

    public String myExport(Map<String, Object> q) {
        Long uid = needLogin();
        List<FundPaymentDO> pays = personalPayments(uid);
        List<Map<String, Object>> rows = filterRows(pays, q);
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("paymentId,applicationNo,materialSummary,paymentTime,originalAmount,refundAmount,confirmedReturnedAmount,pendingConfirmAmount,outstandingAmount,receivableAmount,status,returnId\n");
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            sb.append(csv(r.get("paymentId"))).append(',').append(csv(r.get("applicationNo"))).append(',').append(csv(r.get("materialSummary")))
                    .append(',').append(csv(r.get("paymentTime"))).append(',').append(r.get("originalAmount")).append(',').append(r.get("refundAmount"))
                    .append(',').append(r.get("confirmedReturnedAmount")).append(',').append(r.get("pendingConfirmAmount")).append(',').append(r.get("outstandingAmount"))
                    .append(',').append(r.get("receivableAmount")).append(',').append(csv(r.get("status"))).append(',').append(csv(r.get("returnId"))).append('\n');
            total = total.add(dec(r.get("outstandingAmount")));
        }
        sb.append(totalRow(12, 9, total));
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public PageResult<Map<String, Object>> advancePage(Map<String, Object> q, Integer pageNo, Integer pageSize) {
        Long uid = needLogin();
        boolean all = support.hasPerm(uid, FundConstants.PERM_ADVANCE_QUERY) || support.allFinance(uid);
        List<FundPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapper<FundPaymentDO>().eq(FundPaymentDO::getTenantId, support.loginTenantId())).stream()
                .filter(p -> all || Objects.equals(p.getPayerUserId(), uid))
                .sorted(Comparator.comparing(FundPaymentDO::getPaidAt).thenComparing(FundPaymentDO::getId)).collect(Collectors.toList());
        if (!all && q != null) q.remove("memberId");
        return pageRows(pays, q, pageNo, pageSize);
    }

    public String advanceExport(Map<String, Object> q) {
        Long uid = needLogin();
        support.requirePerm(FundConstants.PERM_STATS_EXPORT);
        List<FundPaymentDO> pays = paymentMapper.selectList(new LambdaQueryWrapper<FundPaymentDO>().eq(FundPaymentDO::getTenantId, support.loginTenantId())).stream()
                .sorted(Comparator.comparing(FundPaymentDO::getPaidAt).thenComparing(FundPaymentDO::getId)).collect(Collectors.toList());
        List<Map<String, Object>> rows = filterRows(pays, q);
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("payerUserId,payerName,payerDeptId,payerDeptName,paymentId,applicationNo,materialSummary,purchaseNo,paymentTime,sourceType,originalAmount,refundAmount,confirmedReturnedAmount,pendingConfirmAmount,outstandingAmount,receivableAmount,status,returnId\n");
        BigDecimal totalOutstanding = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            sb.append(csv(r.get("payerUserId"))).append(',').append(csv(r.get("payerName"))).append(',').append(csv(r.get("payerDeptId"))).append(',').append(csv(r.get("payerDeptName")))
                    .append(',').append(csv(r.get("paymentId"))).append(',').append(csv(r.get("applicationNo"))).append(',').append(csv(r.get("materialSummary")))
                    .append(',').append(csv(r.get("purchaseNo"))).append(',').append(csv(r.get("paymentTime"))).append(',').append(csv(r.get("sourceType")))
                    .append(',').append(r.get("originalAmount")).append(',').append(r.get("refundAmount")).append(',').append(r.get("confirmedReturnedAmount"))
                    .append(',').append(r.get("pendingConfirmAmount")).append(',').append(r.get("outstandingAmount")).append(',').append(r.get("receivableAmount"))
                    .append(',').append(csv(r.get("status"))).append(',').append(csv(r.get("returnId"))).append('\n');
            totalOutstanding = totalOutstanding.add(dec(r.get("outstandingAmount")));
        }
        sb.append(totalRow(18, 15, totalOutstanding));
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> advanceGet(Long paymentId) {
        Long uid = needLogin();
        if (paymentId == null) throw exception(FUND_PARAM_INVALID);
        FundPaymentDO p = paymentMapper.selectByIdAndTenant(paymentId, support.loginTenantId());
        if (p == null) throw exception(FUND_PAYMENT_NOT_EXISTS);
        if (!support.allFinance(uid) && !Objects.equals(p.getPayerUserId(), uid)
                && !support.hasPerm(uid, FundConstants.PERM_ADVANCE_QUERY)) {
            throw new AccessDeniedException("无权查看该支付");
        }
        Map<String, Object> row = row(p);
        return row;
    }

    private PageResult<Map<String, Object>> pageRows(List<FundPaymentDO> pays, Map<String, Object> q, Integer pageNo, Integer pageSize) {
        List<Map<String, Object>> rows = filterRows(pays, q);
        int p = pageNo == null || pageNo < 1 ? 1 : pageNo;
        int sz = pageSize == null || pageSize < 1 ? 10 : Math.min(pageSize, 1000);
        int from = Math.min(rows.size(), (p - 1) * sz);
        return new PageResult<>(rows.subList(from, Math.min(rows.size(), from + sz)), (long) rows.size());
    }

    private List<Map<String, Object>> filterRows(List<FundPaymentDO> pays, Map<String, Object> q) {
        Map<String, Object> query = q == null ? Collections.emptyMap() : q;
        Long memberId = FundSupport.lng(query.get("memberId"));
        Long deptId = FundSupport.lng(query.get("deptId"));
        Long projectId = FundSupport.lng(query.get("projectId"));
        Long categoryId = FundSupport.lng(query.get("categoryId"));
        String fundSource = FundSupport.str(query.get("fundSource"));
        String settleStatus = FundSupport.str(query.get("settleStatus"));
        String keyword = FundSupport.str(query.get("keyword"));
        LocalDate from = parseDate(query.get("startDate"));
        LocalDate to = parseDate(query.get("endDate"));
        LocalDateTime fromT = from == null ? null : from.atStartOfDay();
        LocalDateTime toT = to == null ? null : to.plusDays(1).atStartOfDay();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<Long, ProcurementApplicationDO> apps = appMap();
        for (FundPaymentDO p : pays) {
            if (fromT != null && p.getPaidAt().isBefore(fromT)) continue;
            if (toT != null && !p.getPaidAt().isBefore(toT)) continue;
            if (memberId != null && !Objects.equals(p.getPayerUserId(), memberId)) continue;
            if (deptId != null && !Objects.equals(p.getPayerDeptId(), deptId)) continue;
            if (fundSource != null && !fundSource.isBlank() && !fundSource.equals(p.getSourceType())) continue;
            ProcurementApplicationDO app = apps.get(p.getApplicationId());
            if (projectId != null && app != null && !Objects.equals(strToLong(app.getSeason()), projectId)) continue;
            if (categoryId != null && app != null && !Objects.equals(strToLong(app.getCategory1()), categoryId)) continue;
            Map<String, Object> row = row(p);
            if (row == null) continue;
            if (settleStatus != null && !settleStatus.isBlank()
                    && (!FundConstants.SOURCE_PERSONAL.equals(p.getSourceType()) || !settleStatus.equals(row.get("status")))) continue;
            if (keyword != null && !keyword.isBlank()) {
                String k = keyword.trim();
                boolean hit = (row.get("applicationNo") != null && String.valueOf(row.get("applicationNo")).contains(k))
                        || (row.get("materialSummary") != null && String.valueOf(row.get("materialSummary")).contains(k))
                        || (row.get("purchaseNo") != null && String.valueOf(row.get("purchaseNo")).contains(k));
                if (!hit) continue;
            }
            out.add(row);
        }
        return out;
    }

    private Map<String, Object> row(FundPaymentDO p) {
        FundPurchaseDO purchase = purchaseMapper.selectByIdAndTenant(p.getPurchaseId(), support.loginTenantId());
        ProcurementApplicationDO app = applicationMapper.selectById(p.getApplicationId());
        Map<String, Object> m = purchaseService.paymentRow(p, purchase, app, null);
        // A1 §6.1：每行 returnId = 该 payer 的 pendingConfirmReturnId（有效头仅唯一时给出）
        List<FundRepaymentDO> heads = pendingConfirmHeads(p.getPayerUserId());
        Long returnId = heads.size() == 1 ? heads.get(0).getId() : null;
        m.put("returnId", returnId);
        return m;
    }

    /** 有效待确认头：状态 ∈ {PENDING_CONFIRM, PARTIAL_CONFIRM, OBJECTED} 且 header pendingConfirm>0（按 A1 §6.1）。 */
    private List<FundRepaymentDO> pendingConfirmHeads(Long payerUserId) {
        return repaymentMapper.selectList(new LambdaQueryWrapper<FundRepaymentDO>().eq(FundRepaymentDO::getTenantId, support.loginTenantId())).stream()
                .filter(h -> Objects.equals(h.getPayerUserId(), payerUserId)
                        && (FundConstants.PENDING_CONFIRM.equals(h.getStatus())
                        || FundConstants.PARTIAL_CONFIRM.equals(h.getStatus())
                        || FundConstants.OBJECTED.equals(h.getStatus())))
                .filter(h -> headerPendingConfirm(h).compareTo(BigDecimal.ZERO) > 0)
                .sorted(Comparator.comparing(FundRepaymentDO::getId)).collect(Collectors.toList());
    }

    /** header pendingConfirm = Σ item pending_i（open_i − conflict_i），conflict_i 按 A1 §4.1 FIFO（repayment_id,item.id）。 */
    private BigDecimal headerPendingConfirm(FundRepaymentDO h) {
        List<FundRepaymentItemDO> items = repaymentItemMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                        .eq(FundRepaymentItemDO::getRepaymentId, h.getId()));
        Map<Long, List<FundRepaymentItemDO>> byPayment = new LinkedHashMap<>();
        for (FundRepaymentItemDO it : items) byPayment.computeIfAbsent(it.getPaymentId(), k -> new ArrayList<>()).add(it);
        BigDecimal sum = BigDecimal.ZERO;
        for (Map.Entry<Long, List<FundRepaymentItemDO>> e : byPayment.entrySet()) {
            Long pid = e.getKey();
            FundPaymentDO pay = paymentMapper.selectByIdAndTenant(pid, support.loginTenantId());
            if (pay == null) continue;
            BigDecimal eff = FundSupport.maxZero(FundSupport.nz(pay.getAmount()).subtract(FundSupport.nz(pay.getReversedAmount())));
            BigDecimal rf = FundSupport.maxZero(FundSupport.nz(queryMapper.sumRefundEffectiveByPayment(pid, support.loginTenantId())));
            BigDecimal net = FundSupport.maxZero(eff.subtract(rf));
            BigDecimal c = FundSupport.maxZero(FundSupport.nz(queryMapper.sumConfirmedByPayment(pid, support.loginTenantId())));
            BigDecimal u = FundSupport.maxZero(net.subtract(c));
            BigDecimal f = FundSupport.maxZero(FundSupport.nz(queryMapper.sumOpenByPayment(pid, support.loginTenantId())));
            BigDecimal d = FundSupport.maxZero(f.subtract(u));
            Map<Long, BigDecimal> conflicts;
            if (d.compareTo(BigDecimal.ZERO) > 0) {
                List<FundRepaymentItemDO> all = repaymentItemMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId())
                                .eq(FundRepaymentItemDO::getPaymentId, pid)
                                .orderByAsc(FundRepaymentItemDO::getRepaymentId).orderByAsc(FundRepaymentItemDO::getId));
                conflicts = FundConflicts.conflictsByItem(all, d);
            } else {
                conflicts = Collections.emptyMap();
            }
            for (FundRepaymentItemDO it : e.getValue()) {
                BigDecimal open = FundConflicts.openOf(it);
                BigDecimal conflict = conflicts.getOrDefault(it.getId(), BigDecimal.ZERO).min(open);
                sum = sum.add(FundSupport.maxZero(open.subtract(conflict)));
            }
        }
        return sum;
    }

    // ==================== 统计 ====================

    @Transactional(readOnly = true)
    public Map<String, Object> summary(Map<String, Object> q) {
        Long uid = needLogin();
        support.requirePerm(FundConstants.PERM_STATS_QUERY);
        LocalDate[] range = range(q);
        LocalDate start = range[0], end = range[1];
        LocalDateTime s = start.atStartOfDay(), e = end.plusDays(1).atStartOfDay(), asOf = end.atTime(23, 59, 59, 999_000_000);
        StatsData d = load(q, end.atTime(23, 59, 59, 999_000_000));
        Period p = period(d, s, e);
        Bal b = balance(d, asOf);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("startDate", start.toString());
        r.put("endDate", end.toString());
        r.put("asOfDate", end.toString());
        r.put("purchasePaidTotal", money(p.purchasePaid));
        r.put("refundTotal", money(p.refund));
        r.put("netSpendTotal", money(p.netSpend));
        r.put("personalPaidTotal", money(p.personalPaid));
        r.put("personalNetAdvanceTotal", money(p.personalNet));
        r.put("publicNetSpendTotal", money(p.publicNet));
        r.put("confirmedReturnedTotal", money(b.confirmedReturned));
        r.put("pendingConfirmTotal", money(b.pendingConfirm));
        r.put("teamOutstandingTotal", money(b.teamOutstanding));
        r.put("teamReceivableTotal", money(b.teamReceivable));
        r.put("unsettledMemberCount", b.unsettledMembers.size());
        r.put("unsettledAdvanceCount", b.unsettledPayments);
        return r;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> trend(Map<String, Object> q) {
        needLogin();
        support.requirePerm(FundConstants.PERM_STATS_QUERY);
        LocalDate[] range = range(q);
        LocalDate start = range[0], end = range[1];
        String granularity = FundSupport.str(q == null ? null : q.get("granularity"));
        if (granularity == null || granularity.isBlank()) granularity = "month";
        if (!"month".equals(granularity) && !"quarter".equals(granularity) && !"year".equals(granularity)) {
            throw exception(FUND_PARAM_INVALID);
        }
        StatsData d = load(q, end.atTime(23, 59, 59, 999_000_000));
        List<String> periods = new ArrayList<>();
        List<LocalDate[]> windows = new ArrayList<>();
        LocalDate cur = start;
        while (!cur.isAfter(end)) {
            LocalDate wEnd;
            if ("month".equals(granularity)) wEnd = cur.withDayOfMonth(cur.lengthOfMonth());
            else if ("quarter".equals(granularity)) {
                int qm = ((cur.getMonthValue() - 1) / 3) * 3 + 3;
                wEnd = LocalDate.of(cur.getYear(), qm, 1).withDayOfMonth(LocalDate.of(cur.getYear(), qm, 1).lengthOfMonth());
            } else wEnd = LocalDate.of(cur.getYear(), 12, 31);
            if (wEnd.isAfter(end)) wEnd = end;
            windows.add(new LocalDate[]{cur, wEnd});
            periods.add(periodKey(cur, granularity));
            cur = wEnd.plusDays(1);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < windows.size(); i++) {
            LocalDate ws = windows.get(i)[0], we = windows.get(i)[1];
            Period pp = period(d, ws.atStartOfDay(), we.plusDays(1).atStartOfDay());
            Bal bb = balance(d, we.atTime(23, 59, 59, 999_000_000));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("period", periods.get(i));
            m.put("purchasePaid", money(pp.purchasePaid));
            m.put("refund", money(pp.refund));
            m.put("netSpend", money(pp.netSpend));
            m.put("outstandingEnd", money(bb.teamOutstanding));
            m.put("personalPaid", money(pp.personalPaid));
            m.put("personalNetAdvance", money(pp.personalNet));
            m.put("publicNetSpend", money(pp.publicNet));
            m.put("confirmedReturned", money(bb.confirmedReturned));
            m.put("pendingConfirm", money(bb.pendingConfirm));
            m.put("receivableEnd", money(bb.teamReceivable));
            out.add(m);
        }
        return out;
    }

    private String periodKey(LocalDate d, String granularity) {
        if ("month".equals(granularity)) return String.format("%04d-%02d", d.getYear(), d.getMonthValue());
        if ("quarter".equals(granularity)) return d.getYear() + "-Q" + ((d.getMonthValue() - 1) / 3 + 1);
        return String.valueOf(d.getYear());
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> breakdown(Map<String, Object> q) {
        Long uid = needLogin();
        support.requirePerm(FundConstants.PERM_STATS_QUERY);
        LocalDate[] range = range(q);
        LocalDate start = range[0], end = range[1];
        String dimension = FundSupport.str(q == null ? null : q.get("dimension"));
        if (dimension == null || dimension.isBlank()) dimension = "member";
        if (!Arrays.asList("member", "dept", "category", "fundSource", "settleStatus").contains(dimension)) {
            throw exception(FUND_PARAM_INVALID);
        }
        LocalDateTime s = start.atStartOfDay(), e = end.plusDays(1).atStartOfDay(), asOf = end.atTime(23, 59, 59, 999_000_000);
        StatsData d = load(q, asOf);
        List<Map<String, Object>> out = new ArrayList<>();
        Map<Long, Flow> flows = new HashMap<>();
        if (!"settleStatus".equals(dimension)) period(d, s, e, flows);
        if ("member".equals(dimension)) {
            Set<Long> items = d.ledger.stream().filter(ev -> ev.getOperateTime() != null
                    && !ev.getOperateTime().isBefore(s) && ev.getOperateTime().isBefore(e)
                    && ev.getRepaymentItemId() != null).map(FundLedgerDO::getRepaymentItemId).collect(Collectors.toSet());
            for (FundRepaymentItemDO item : d.repaymentItems) {
                if (items.contains(item.getId())) flows.computeIfAbsent(item.getPaymentId(), k -> new Flow());
            }
        }
        Map<String, BigDecimal> amt = new LinkedHashMap<>(), net = new HashMap<>();
        Map<String, BigDecimal> outstanding = new HashMap<>(), receivable = new HashMap<>();
        Map<String, Integer> cnt = new HashMap<>(), unsettled = new HashMap<>();
        Map<String, String> labels = new HashMap<>();
        if ("fundSource".equals(dimension)) {
            amt.put("PERSONAL", BigDecimal.ZERO);
            amt.put("PUBLIC", BigDecimal.ZERO);
            labels.put("PERSONAL", "个人垫付");
            labels.put("PUBLIC", "对公支付");
        }
        for (FundPaymentDO p : d.payments) {
            Flow flow = flows.get(p.getId());
            String key;
            if ("member".equals(dimension) || "settleStatus".equals(dimension)) {
                if (!FundConstants.SOURCE_PERSONAL.equals(p.getSourceType())) continue;
                PerPay pp = perPay(d, p, asOf);
                if (pp == null) continue;
                if ("settleStatus".equals(dimension)) {
                    if (pp.aEff.signum() <= 0) continue;
                    key = status(pp);
                    labels.put(key, statusLabel(key));
                    amt.merge(key, pp.u, BigDecimal::add);
                    cnt.merge(key, 1, Integer::sum);
                    continue;
                }
                // 发生额取期间事件；期末存量不能按支付日期截断。
                if (flow == null && pp.u.signum() == 0 && pp.r.signum() == 0 && pp.open.signum() == 0) continue;
                key = String.valueOf(p.getPayerUserId());
                outstanding.merge(key, pp.u, BigDecimal::add);
                receivable.merge(key, pp.r, BigDecimal::add);
                if (pp.u.signum() > 0) unsettled.merge(key, 1, Integer::sum);
                if (flow != null) net.merge(key, flow.paid.subtract(flow.refund), BigDecimal::add);
            } else {
                if (flow == null || (flow.count == 0 && flow.paid.signum() == 0)) continue;
                if ("dept".equals(dimension)) {
                    key = Objects.toString(p.getPayerDeptId(), "NONE");
                    labels.put(key, Objects.toString(p.getPayerDeptName(), key));
                } else if ("category".equals(dimension)) {
                    ProcurementApplicationDO app = d.apps.get(p.getApplicationId());
                    key = app == null ? "NONE" : Objects.toString(app.getCategory1(), "NONE");
                } else key = p.getSourceType();
            }
            amt.merge(key, flow == null ? BigDecimal.ZERO : flow.paid, BigDecimal::add);
            cnt.merge(key, flow == null ? 0 : flow.count, Integer::sum);
        }
        BigDecimal total = amt.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        for (String key : amt.keySet()) {
            Map<String, Object> m = baseBreak(key, labels.getOrDefault(key, key), amt.get(key), cnt.getOrDefault(key, 0), total);
            if ("member".equals(dimension)) {
                m.put("netAmount", money(net.getOrDefault(key, BigDecimal.ZERO)));
                m.put("outstandingAmount", money(outstanding.get(key)));
                m.put("receivableAmount", money(receivable.get(key)));
                m.put("unsettledCount", unsettled.getOrDefault(key, 0));
            }
            out.add(m);
        }
        out.sort((a, b) -> {
            int c = dec(b.get("amount")).compareTo(dec(a.get("amount")));
            return c != 0 ? c : String.valueOf(a.get("key")).compareTo(String.valueOf(b.get("key")));
        });
        return out;
    }

    public String statsExport(Map<String, Object> q) {
        Long uid = needLogin();
        support.requirePerm(FundConstants.PERM_STATS_EXPORT);
        support.requirePerm(FundConstants.PERM_STATS_QUERY);
        List<Map<String, Object>> rows = breakdown(q);
        BigDecimal totalAmount = BigDecimal.ZERO;
        long totalCount = 0;
        BigDecimal totalOutstanding = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            totalAmount = totalAmount.add(dec(r.get("amount")));
            totalCount += lng(r.get("count"));
            totalOutstanding = totalOutstanding.add(dec(r.get("outstandingAmount")));
        }
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("key,label,amount,count,share_percent,outstanding_amount,unsettled_count\n");
        for (Map<String, Object> r : rows) {
            sb.append(csv(r.get("key"))).append(',').append(csv(r.get("label"))).append(',').append(r.get("amount")).append(',')
                    .append(csv(r.get("count"))).append(',').append(r.get("sharePercent")).append(',')
                    .append(csv(r.get("outstandingAmount"))).append(',').append(csv(r.get("unsettledCount"))).append('\n');
        }
        sb.append("TOTAL,合计,").append(money(totalAmount)).append(',').append(totalCount).append(totalAmount.signum() > 0 ? ",100.00," : ",0.00,").append(money(totalOutstanding)).append(",\n");
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> aging(Map<String, Object> q) {
        Long uid = needLogin();
        support.requirePerm(FundConstants.PERM_STATS_QUERY);
        LocalDate asOf = q != null && q.get("asOfDate") != null ? parseDate(q.get("asOfDate")) : null;
        if (asOf == null) asOf = LocalDate.now();
        LocalDateTime asOfT = asOf.atTime(23, 59, 59, 999_000_000);
        StatsData d = load(q, asOfT);
        String[] buckets = {"0-7", "8-30", "31-60", "60+"};
        Map<String, BigDecimal> amt = new LinkedHashMap<>();
        Map<String, Integer> cnt = new LinkedHashMap<>();
        for (String b : buckets) { amt.put(b, BigDecimal.ZERO); cnt.put(b, 0); }
        for (FundPaymentDO p : d.payments) {
            if (!FundConstants.SOURCE_PERSONAL.equals(p.getSourceType())) continue;
            PerPay pp = perPay(d, p, asOfT);
            if (pp == null || pp.u.compareTo(BigDecimal.ZERO) <= 0) continue;
            String b = bucket(p, asOf);
            amt.merge(b, pp.u, BigDecimal::add);
            cnt.merge(b, 1, Integer::sum);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (String b : buckets) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("bucket", b);
            m.put("amount", money(amt.get(b)));
            m.put("count", cnt.get(b));
            out.add(m);
        }
        return out;
    }

    // ==================== 事件重建 ====================

    private static class StatsData {
        List<FundPaymentDO> payments = new ArrayList<>();
        List<FundRefundItemDO> refundItems = new ArrayList<>();
        List<FundRefundDO> refunds = new ArrayList<>();
        List<FundLedgerDO> ledger = new ArrayList<>();
        List<FundRepaymentItemDO> repaymentItems = new ArrayList<>();
        List<FundRepaymentDO> repayments = new ArrayList<>();
        List<FundReceivableReturnItemDO> returnItems = new ArrayList<>();
        List<FundReceivableReturnDO> returns = new ArrayList<>();
        Map<Long, ProcurementApplicationDO> apps = new HashMap<>();

        Map<Long, FundLedgerDO> paymentEntry = new HashMap<>();
        Map<Long, List<FundLedgerDO>> reversalOf = new HashMap<>();
    }

    private String status(PerPay pp) {
        return purchaseService.primaryStatus(pp.aEff, pp.rf, pp.confirmed, pp.returned, pp.u, pp.d, pp.r, pp.open, pp.disputed);
    }

    private static String bucket(FundPaymentDO p, LocalDate end) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(p.getPaidAt().toLocalDate(), end);
        return days <= 7 ? "0-7" : days <= 30 ? "8-30" : days <= 60 ? "31-60" : "60+";
    }

    private StatsData load(Map<String, Object> q, LocalDateTime end) {
        StatsData d = new StatsData();
        d.payments = paymentMapper.selectList(new LambdaQueryWrapper<FundPaymentDO>().eq(FundPaymentDO::getTenantId, support.loginTenantId()));
        d.refundItems = refundItemMapper.selectList(new LambdaQueryWrapper<FundRefundItemDO>().eq(FundRefundItemDO::getTenantId, support.loginTenantId()));
        d.refunds = refundMapper.selectList(new LambdaQueryWrapper<FundRefundDO>().eq(FundRefundDO::getTenantId, support.loginTenantId()));
        d.ledger = ledgerMapper.selectList(new LambdaQueryWrapper<FundLedgerDO>().eq(FundLedgerDO::getTenantId, support.loginTenantId()));
        d.repaymentItems = repaymentItemMapper.selectList(new LambdaQueryWrapper<FundRepaymentItemDO>().eq(FundRepaymentItemDO::getTenantId, support.loginTenantId()));
        d.repayments = repaymentMapper.selectList(new LambdaQueryWrapper<FundRepaymentDO>().eq(FundRepaymentDO::getTenantId, support.loginTenantId()));
        d.returnItems = returnItemMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnItemDO>().eq(FundReceivableReturnItemDO::getTenantId, support.loginTenantId()));
        d.returns = returnMapper.selectList(new LambdaQueryWrapper<FundReceivableReturnDO>().eq(FundReceivableReturnDO::getTenantId, support.loginTenantId()));
        for (ProcurementApplicationDO a : applicationMapper.selectList(null)) d.apps.put(a.getId(), a);

        d.ledger.sort(Comparator.comparing(FundLedgerDO::getOperateTime, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(FundLedgerDO::getId));
        for (FundLedgerDO e : d.ledger) {
            if (FundConstants.BIZ_PAYMENT_REGISTERED.equals(e.getBizType()) && e.getPaymentId() != null) d.paymentEntry.putIfAbsent(e.getPaymentId(), e);
            if (FundConstants.BIZ_REVERSAL.equals(e.getBizType()) && e.getReversalOfId() != null)
                d.reversalOf.computeIfAbsent(e.getReversalOfId(), k -> new ArrayList<>()).add(e);
        }
        if (q == null) return d;
        Long member = FundSupport.lng(q.get("memberId")), dept = FundSupport.lng(q.get("deptId"));
        String source = FundSupport.str(q.get("fundSource")), state = FundSupport.str(q.get("settleStatus"));
        String season = FundSupport.str(q.get("season")), category = FundSupport.str(q.get("category"));
        String age = FundSupport.str(q.get("agingBucket"));
        if (member == null && dept == null && source == null && state == null && season == null && category == null && age == null) return d;
        d.payments = d.payments.stream().filter(p -> {
            if (member != null && !member.equals(p.getPayerUserId())) return false;
            if (dept != null && !dept.equals(p.getPayerDeptId())) return false;
            if (source != null && !source.equals(p.getSourceType())) return false;
            ProcurementApplicationDO app = d.apps.get(p.getApplicationId());
            if (season != null && (app == null || !season.equals(app.getSeason()))) return false;
            if (category != null && (app == null || !category.equals(app.getCategory1()))) return false;
            if (state == null && age == null) return true;
            if (!FundConstants.SOURCE_PERSONAL.equals(p.getSourceType())) return false;
            PerPay pp = perPay(d, p, end);
            return pp != null && (state == null || state.equals(status(pp)))
                    && (age == null || (pp.u.signum() > 0 && age.equals(bucket(p, end.toLocalDate()))));
        }).collect(Collectors.toList());
        Set<Long> ids = d.payments.stream().map(FundPaymentDO::getId).collect(Collectors.toSet());
        d.refundItems = d.refundItems.stream().filter(r -> ids.contains(r.getPaymentId())).collect(Collectors.toList());
        return d;
    }

    private static class Period {
        BigDecimal purchasePaid = BigDecimal.ZERO, refund = BigDecimal.ZERO, netSpend = BigDecimal.ZERO;
        BigDecimal personalPaid = BigDecimal.ZERO, personalRefund = BigDecimal.ZERO, personalNet = BigDecimal.ZERO;
        BigDecimal publicPaid = BigDecimal.ZERO, publicRefund = BigDecimal.ZERO, publicNet = BigDecimal.ZERO;
    }

    private static class Flow {
        BigDecimal paid = BigDecimal.ZERO, refund = BigDecimal.ZERO;
        int count;
    }

    private Period period(StatsData d, LocalDateTime s, LocalDateTime e) {
        return period(d, s, e, null);
    }

    private Period period(StatsData d, LocalDateTime s, LocalDateTime e, Map<Long, Flow> flows) {
        Period p = new Period();
        for (FundPaymentDO pay : d.payments) {
            if (pay.getPaidAt() == null || pay.getPaidAt().isBefore(s) || !pay.getPaidAt().isBefore(e)) continue;
            BigDecimal a = FundSupport.nz(pay.getAmount());
            p.purchasePaid = p.purchasePaid.add(a);
            if (flows != null) {
                Flow f = flows.computeIfAbsent(pay.getId(), k -> new Flow());
                f.paid = f.paid.add(a);
                f.count++;
            }
            if (FundConstants.SOURCE_PERSONAL.equals(pay.getSourceType())) p.personalPaid = p.personalPaid.add(a);
            else if (FundConstants.SOURCE_PUBLIC.equals(pay.getSourceType())) p.publicPaid = p.publicPaid.add(a);
        }
        // 支付反向：作用于期间
        for (FundLedgerDO ev : d.ledger) {
            if (!FundConstants.BIZ_REVERSAL.equals(ev.getBizType()) || ev.getOperateTime() == null) continue;
            if (ev.getOperateTime().isBefore(s) || !ev.getOperateTime().isBefore(e)) continue;
            FundLedgerDO target = findLedger(d, ev.getReversalOfId());
            if (target == null || !FundConstants.BIZ_PAYMENT_REGISTERED.equals(target.getBizType())) continue;
            FundPaymentDO pay = findPayment(d, target.getPaymentId());
            if (pay == null) continue;
            BigDecimal a = FundSupport.nz(ev.getAmount());
            p.purchasePaid = p.purchasePaid.subtract(a);
            if (flows != null) {
                Flow f = flows.computeIfAbsent(pay.getId(), k -> new Flow());
                f.paid = f.paid.subtract(a);
            }
            if (FundConstants.SOURCE_PERSONAL.equals(pay.getSourceType())) p.personalPaid = p.personalPaid.subtract(a);
            else if (FundConstants.SOURCE_PUBLIC.equals(pay.getSourceType())) p.publicPaid = p.publicPaid.subtract(a);
        }
        Map<Long, LocalDate> refundDate = new HashMap<>();
        for (FundRefundDO r : d.refunds) refundDate.put(r.getId(), r.getRefundDate());
        for (FundRefundItemDO ri : d.refundItems) {
            LocalDate rd = refundDate.get(ri.getRefundId());
            if (rd == null) continue;
            LocalDateTime rt = rd.atStartOfDay();
            if (rt.isBefore(s) || !rt.isBefore(e)) continue;
            BigDecimal a = FundSupport.nz(ri.getAmount());
            p.refund = p.refund.add(a);
            if (flows != null) {
                Flow f = flows.computeIfAbsent(ri.getPaymentId(), k -> new Flow());
                f.refund = f.refund.add(a);
            }
            if (FundConstants.SOURCE_PERSONAL.equals(ri.getSourceType())) p.personalRefund = p.personalRefund.add(a);
            else if (FundConstants.SOURCE_PUBLIC.equals(ri.getSourceType())) p.publicRefund = p.publicRefund.add(a);
        }
        for (FundLedgerDO ev : d.ledger) {
            if (!FundConstants.BIZ_REVERSAL.equals(ev.getBizType()) || ev.getRefundItemId() == null || ev.getOperateTime() == null) continue;
            if (ev.getOperateTime().isBefore(s) || !ev.getOperateTime().isBefore(e)) continue;
            FundRefundItemDO ri = findRefundItem(d, ev.getRefundItemId());
            if (ri == null) continue;
            BigDecimal a = FundSupport.nz(ev.getAmount());
            p.refund = p.refund.subtract(a);
            if (flows != null) {
                Flow f = flows.computeIfAbsent(ri.getPaymentId(), k -> new Flow());
                f.refund = f.refund.subtract(a);
            }
            if (FundConstants.SOURCE_PERSONAL.equals(ri.getSourceType())) p.personalRefund = p.personalRefund.subtract(a);
            else if (FundConstants.SOURCE_PUBLIC.equals(ri.getSourceType())) p.publicRefund = p.publicRefund.subtract(a);
        }
        p.netSpend = p.purchasePaid.subtract(p.refund);
        p.personalNet = p.personalPaid.subtract(p.personalRefund);
        p.publicNet = p.publicPaid.subtract(p.publicRefund);
        return p;
    }

    private static class PerPay {
        BigDecimal aEff = BigDecimal.ZERO, rf = BigDecimal.ZERO, net = BigDecimal.ZERO, confirmed = BigDecimal.ZERO,
                returned = BigDecimal.ZERO, open = BigDecimal.ZERO, u = BigDecimal.ZERO, r = BigDecimal.ZERO, d = BigDecimal.ZERO,
                pending = BigDecimal.ZERO, disputed = BigDecimal.ZERO, r0 = BigDecimal.ZERO, inFlight = BigDecimal.ZERO;
    }

    private static class Bal {
        BigDecimal confirmedReturned = BigDecimal.ZERO, pendingConfirm = BigDecimal.ZERO, teamOutstanding = BigDecimal.ZERO, teamReceivable = BigDecimal.ZERO;
        int unsettledPayments = 0;
        Set<Long> unsettledMembers = new HashSet<>();
    }

    private Bal balance(StatsData d, LocalDateTime asOf) {
        Bal b = new Bal();
        for (FundPaymentDO p : d.payments) {
            PerPay pp = perPay(d, p, asOf);
            if (pp == null || pp.aEff.compareTo(BigDecimal.ZERO) <= 0) continue;
            if (FundConstants.SOURCE_PERSONAL.equals(p.getSourceType())) {
                b.confirmedReturned = b.confirmedReturned.add(pp.confirmed);
                b.pendingConfirm = b.pendingConfirm.add(pp.pending);
                b.teamOutstanding = b.teamOutstanding.add(pp.u);
                b.teamReceivable = b.teamReceivable.add(pp.r);
                if (pp.u.compareTo(BigDecimal.ZERO) > 0) {
                    b.unsettledPayments++;
                    if (p.getPayerUserId() != null) b.unsettledMembers.add(p.getPayerUserId());
                }
            }
        }
        return b;
    }

    private PerPay perPay(StatsData d, FundPaymentDO p, LocalDateTime asOf) {
        if (p.getPaidAt() == null || p.getPaidAt().isAfter(asOf)) return null;
        PerPay pp = new PerPay();
        BigDecimal amount = FundSupport.nz(p.getAmount());
        BigDecimal rev = BigDecimal.ZERO;
        FundLedgerDO payEntry = d.paymentEntry.get(p.getId());
        if (payEntry != null) rev = reversedBy(d, payEntry.getId(), asOf);
        pp.aEff = amount.subtract(rev);
        // 退款 Rf
        for (FundRefundItemDO ri : d.refundItems) {
            if (!Objects.equals(ri.getPaymentId(), p.getId())) continue;
            FundRefundDO r = findRefund(d, ri.getRefundId());
            if (r == null || r.getRefundDate() == null || r.getRefundDate().atStartOfDay().isAfter(asOf)) continue;
            BigDecimal a = FundSupport.nz(ri.getAmount());
            // 退款冲销：以 REVERSAL 流水上 refundItemId 标记（按流水时间）
            a = a.subtract(refundReversed(d, ri.getId(), asOf));
            pp.rf = pp.rf.add(a);
        }
        pp.net = pp.aEff.subtract(pp.rf);
        // 归还 items
        List<FundRepaymentItemDO> items = new ArrayList<>();
        Map<Long, BigDecimal> openById = new HashMap<>();
        LocalDateTime regTime = null;
        for (FundRepaymentItemDO it : d.repaymentItems) {
            if (!Objects.equals(it.getPaymentId(), p.getId())) continue;
            if (!registered(d, it, asOf)) continue;
            items.add(it);
            BigDecimal c = confirmedOf(d, it, asOf);
            BigDecimal v = voidedOf(d, it, asOf);
            pp.confirmed = pp.confirmed.add(c);
            BigDecimal itemOpen = FundSupport.maxZero(FundSupport.nz(it.getAmount()).subtract(c).subtract(v));
            pp.open = pp.open.add(itemOpen);
            if (it.getId() != null) openById.put(it.getId(), itemOpen);
        }
        // 应退返还（确认口径按流水时间；在途按登记时间）
        for (FundReceivableReturnItemDO it : d.returnItems) {
            if (!Objects.equals(it.getPaymentId(), p.getId())) continue;
            FundReceivableReturnDO h = findReturn(d, it.getReturnId());
            if (h == null || !registeredReturn(d, it, h, asOf)) continue;
            BigDecimal c = returnConfirmedOf(d, it, asOf);
            pp.returned = pp.returned.add(c);
            if (FundConstants.PENDING_CONFIRM.equals(h.getStatus()) && h.getReturnDate() != null && !h.getReturnDate().atStartOfDay().isAfter(asOf)) {
                // 在途：以未确认/未作废的登记额为限
                BigDecimal remain = FundSupport.nz(it.getAmount()).subtract(FundSupport.nz(it.getVoidedAmount()));
                pp.inFlight = pp.inFlight.add(FundSupport.maxZero(remain));
            }
        }
        pp.r0 = FundSupport.maxZero(pp.confirmed.subtract(pp.net));
        pp.r = FundSupport.maxZero(pp.r0.subtract(pp.returned));
        pp.u = FundSupport.maxZero(pp.net.subtract(pp.confirmed));
        pp.d = FundSupport.maxZero(pp.open.subtract(pp.u));
        pp.pending = pp.open.min(pp.u);
        // 争议（A1 §4.1/§4.3 as-of 口径，与 itemVO 同一 FIFO）：D 按 (repayment_id ASC, item.id ASC)
        // 分摊到 as-of open_i 得 conflict_i；pending_i = open_i − conflict_i；仅 header 在 asOf 时“异议活跃”的 item 计入。
        BigDecimal disputedTotal = BigDecimal.ZERO;
        if (pp.d.compareTo(BigDecimal.ZERO) > 0) {
            Map<Long, BigDecimal> conflicts = FundConflicts.allocateByOpen(items, openById, pp.d);
            Map<Long, Boolean> objectedByHeader = new HashMap<>();
            for (FundRepaymentItemDO it : items) {
                BigDecimal itemOpen = openById.getOrDefault(it.getId(), BigDecimal.ZERO);
                if (itemOpen.compareTo(BigDecimal.ZERO) <= 0) continue;
                FundRepaymentDO h = findRepayment(d, it.getRepaymentId());
                if (h == null) continue;
                boolean objected = objectedByHeader.computeIfAbsent(h.getId(),
                        id -> lastObjectionEvent(d, id, asOf).equals("OBJECTED"));
                if (!objected) continue;
                BigDecimal conflict = conflicts.getOrDefault(it.getId(), BigDecimal.ZERO).min(itemOpen);
                disputedTotal = disputedTotal.add(FundSupport.maxZero(itemOpen.subtract(conflict)));
            }
        }
        pp.disputed = disputedTotal.min(pp.pending);
        return pp;
    }

    private String lastObjectionEvent(StatsData d, Long repaymentId, LocalDateTime asOf) {
        String last = null;
        for (FundLedgerDO e : d.ledger) {
            if (!Objects.equals(e.getRepaymentId(), repaymentId) || e.getOperateTime() == null || e.getOperateTime().isAfter(asOf)) continue;
            if (FundConstants.BIZ_REPAYMENT_OBJECTED.equals(e.getBizType())) last = "OBJECTED";
            else if (FundConstants.BIZ_REPAYMENT_OBJECTION_WITHDRAWN.equals(e.getBizType())) last = "WITHDRAWN";
            else if (FundConstants.BIZ_REPAYMENT_VOIDED.equals(e.getBizType())) last = "VOIDED";
            else if (FundConstants.BIZ_REPAYMENT_CONFIRMED.equals(e.getBizType())) last = "CONFIRMED";
        }
        return last == null ? "" : last;
    }

    private boolean registered(StatsData d, FundRepaymentItemDO it, LocalDateTime asOf) {
        for (FundLedgerDO e : d.ledger) {
            if (Objects.equals(e.getRepaymentItemId(), it.getId()) && FundConstants.BIZ_REPAYMENT_REGISTERED.equals(e.getBizType())) {
                return e.getOperateTime() != null && !e.getOperateTime().isAfter(asOf);
            }
        }
        return it.getCreateTime() == null || !it.getCreateTime().isAfter(asOf);
    }

    private boolean registeredReturn(StatsData d, FundReceivableReturnItemDO it, FundReceivableReturnDO h, LocalDateTime asOf) {
        for (FundLedgerDO e : d.ledger) {
            if (Objects.equals(e.getReceivableReturnItemId(), it.getId()) && FundConstants.BIZ_RECEIVABLE_RETURN_REGISTERED.equals(e.getBizType())) {
                return e.getOperateTime() != null && !e.getOperateTime().isAfter(asOf);
            }
        }
        return h.getCreateTime() == null || !h.getCreateTime().isAfter(asOf);
    }

    private BigDecimal reversedBy(StatsData d, Long entryId, LocalDateTime asOf) {
        BigDecimal s = BigDecimal.ZERO;
        for (FundLedgerDO e : d.reversalOf.getOrDefault(entryId, Collections.emptyList())) {
            if (e.getOperateTime() != null && !e.getOperateTime().isAfter(asOf)) s = s.add(FundSupport.nz(e.getAmount()));
        }
        return s;
    }

    private BigDecimal refundReversed(StatsData d, Long refundItemId, LocalDateTime asOf) {
        BigDecimal s = BigDecimal.ZERO;
        for (FundLedgerDO e : d.ledger) {
            if (FundConstants.BIZ_REVERSAL.equals(e.getBizType()) && Objects.equals(e.getRefundItemId(), refundItemId)
                    && e.getOperateTime() != null && !e.getOperateTime().isAfter(asOf)) {
                s = s.add(FundSupport.nz(e.getAmount()));
            }
        }
        return s;
    }

    private BigDecimal confirmedOf(StatsData d, FundRepaymentItemDO it, LocalDateTime asOf) {
        BigDecimal s = BigDecimal.ZERO;
        for (FundLedgerDO e : d.ledger) {
            if (!Objects.equals(e.getRepaymentItemId(), it.getId())) continue;
            if (FundConstants.BIZ_REPAYMENT_CONFIRMED.equals(e.getBizType()) && e.getOperateTime() != null && !e.getOperateTime().isAfter(asOf)) {
                s = s.add(FundSupport.nz(e.getAmount()));
            }
        }
        // 冲销：REVERSAL 流水指向确认流水（通过 reversal_of_id 且 repaymentItemId 相同）
        for (FundLedgerDO e : d.ledger) {
            if (!Objects.equals(e.getRepaymentItemId(), it.getId()) || !FundConstants.BIZ_REVERSAL.equals(e.getBizType()) || e.getOperateTime() == null || e.getOperateTime().isAfter(asOf)) continue;
            FundLedgerDO t = findLedger(d, e.getReversalOfId());
            if (t != null && FundConstants.BIZ_REPAYMENT_CONFIRMED.equals(t.getBizType())) s = s.subtract(FundSupport.nz(e.getAmount()));
        }
        return s.max(BigDecimal.ZERO);
    }

    private BigDecimal voidedOf(StatsData d, FundRepaymentItemDO it, LocalDateTime asOf) {
        BigDecimal s = BigDecimal.ZERO;
        for (FundLedgerDO e : d.ledger) {
            if (!Objects.equals(e.getRepaymentItemId(), it.getId()) || e.getOperateTime() == null || e.getOperateTime().isAfter(asOf)) continue;
            if (FundConstants.BIZ_REPAYMENT_VOIDED.equals(e.getBizType())) s = s.add(FundSupport.nz(e.getAmount()));
            else if (FundConstants.BIZ_RECONCILE_RESOLVED.equals(e.getBizType()) && FundSupport.nz(e.getAmount()).compareTo(BigDecimal.ZERO) > 0) s = s.add(FundSupport.nz(e.getAmount()));
        }
        return s;
    }

    private BigDecimal returnConfirmedOf(StatsData d, FundReceivableReturnItemDO it, LocalDateTime asOf) {
        BigDecimal s = BigDecimal.ZERO;
        for (FundLedgerDO e : d.ledger) {
            if (!Objects.equals(e.getReceivableReturnItemId(), it.getId()) || e.getOperateTime() == null || e.getOperateTime().isAfter(asOf)) continue;
            if (FundConstants.BIZ_RECEIVABLE_RETURN_CONFIRMED.equals(e.getBizType())) s = s.add(FundSupport.nz(e.getAmount()));
            else if (FundConstants.BIZ_REVERSAL.equals(e.getBizType())) s = s.subtract(FundSupport.nz(e.getAmount()));
        }
        return s.max(BigDecimal.ZERO);
    }

    private FundLedgerDO findLedger(StatsData d, Long id) {
        if (id == null) return null;
        for (FundLedgerDO e : d.ledger) if (Objects.equals(e.getId(), id)) return e;
        return null;
    }
    private FundPaymentDO findPayment(StatsData d, Long id) {
        if (id == null) return null;
        for (FundPaymentDO p : d.payments) if (Objects.equals(p.getId(), id)) return p;
        return null;
    }
    private FundRefundDO findRefund(StatsData d, Long id) {
        if (id == null) return null;
        for (FundRefundDO r : d.refunds) if (Objects.equals(r.getId(), id)) return r;
        return null;
    }
    private FundRefundItemDO findRefundItem(StatsData d, Long id) {
        if (id == null) return null;
        for (FundRefundItemDO r : d.refundItems) if (Objects.equals(r.getId(), id)) return r;
        return null;
    }
    private FundRepaymentDO findRepayment(StatsData d, Long id) {
        if (id == null) return null;
        for (FundRepaymentDO r : d.repayments) if (Objects.equals(r.getId(), id)) return r;
        return null;
    }
    private FundReceivableReturnDO findReturn(StatsData d, Long id) {
        if (id == null) return null;
        for (FundReceivableReturnDO r : d.returns) if (Objects.equals(r.getId(), id)) return r;
        return null;
    }

    // ==================== 通用 ====================

    private Long needLogin() {
        Long id = SecurityFrameworkUtils.getLoginUserId();
        if (id == null) throw new AccessDeniedException("未登录");
        return id;
    }

    private LocalDate[] range(Map<String, Object> q) {
        LocalDate today = LocalDate.now();
        LocalDate start = q != null ? parseDate(q.get("startDate")) : null;
        LocalDate end = q != null ? parseDate(q.get("endDate")) : null;
        if (start == null) start = today.withDayOfMonth(1);
        if (end == null) end = today;
        if (start.isAfter(end) || java.time.temporal.ChronoUnit.DAYS.between(start, end) > 366) throw exception(FUND_PARAM_INVALID);
        return new LocalDate[]{start, end};
    }

    private static LocalDate parseDate(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try { return LocalDate.parse(s, DATE_FMT); } catch (Exception e) { throw exception(FUND_PARAM_INVALID); }
    }

    private List<FundPaymentDO> personalPayments(Long uid) {
        return paymentMapper.selectList(new LambdaQueryWrapper<FundPaymentDO>()
                .eq(FundPaymentDO::getTenantId, support.loginTenantId())
                .eq(FundPaymentDO::getSourceType, FundConstants.SOURCE_PERSONAL)
                .eq(FundPaymentDO::getPayerUserId, uid)
                .orderByAsc(FundPaymentDO::getPaidAt).orderByAsc(FundPaymentDO::getId));
    }

    private Map<Long, ProcurementApplicationDO> appMap() {
        Map<Long, ProcurementApplicationDO> m = new HashMap<>();
        for (ProcurementApplicationDO a : applicationMapper.selectList(null)) m.put(a.getId(), a);
        return m;
    }

    private static String totalRow(int width, int column, BigDecimal total) {
        String[] cells = new String[width];
        Arrays.fill(cells, "");
        cells[0] = "TOTAL";
        cells[1] = "合计";
        cells[column - 1] = money(total);
        return String.join(",", cells) + "\n";
    }

    private Map<String, Object> baseBreak(String key, String label, BigDecimal amount, long count, BigDecimal total) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("amount", money(amount));
        m.put("count", count);
        String share = "0.00";
        if (total != null && total.compareTo(BigDecimal.ZERO) > 0) {
            share = FundSupport.nz(amount).multiply(new BigDecimal("100")).divide(total, 2, RoundingMode.HALF_UP).toPlainString();
        }
        m.put("sharePercent", share);
        m.put("netAmount", "0.00");
        m.put("outstandingAmount", "0.00");
        m.put("unsettledCount", 0);
        return m;
    }

    private String statusLabel(String st) {
        switch (st) {
            case "pending_return": return "待归还";
            case "pending_confirm": return "待确认到账";
            case "partial": return "部分确认";
            case "objected": return "有异议";
            case "receivable": return "应退未退";
            case "reversed": return "已冲销";
            default: return "已结清";
        }
    }

    private static String money(BigDecimal v) { return FundSupport.money(v); }
    private static BigDecimal dec(Object v) { return FundSupport.dec(v) == null ? BigDecimal.ZERO : FundSupport.dec(v); }
    private static long lng(Object v) { Long x = FundSupport.lng(v); return x == null ? 0 : x; }
    private static Long strToLong(String s) { if (s == null || s.isBlank()) return null; try { return Long.valueOf(s.trim()); } catch (Exception e) { return null; } }
    private static String csv(Object v) {
        if (v == null) return "";
        String s = String.valueOf(v);
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) return "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }
}
