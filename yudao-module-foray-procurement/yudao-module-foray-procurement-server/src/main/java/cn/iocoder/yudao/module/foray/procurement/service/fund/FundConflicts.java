package cn.iocoder.yudao.module.foray.procurement.service.fund;

import cn.iocoder.yudao.module.foray.procurement.dal.dataobject.fund.FundRepaymentItemDO;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A1 §4.1 FIFO 冲突分摊：payment 级冲突 D = max(0, F - U) 按 (repayment_id ASC, item.id ASC)
 * 依次分配到各 item 的 open 上（conflict_i = min(open_i, 剩余 D)）。
 * 确认、itemVO、退款冲突记录、对账取消共用同一口径，不落库。
 */
final class FundConflicts {

    private FundConflicts() {
    }

    /** item 当前未结额：open_i = max(0, amount - confirmed + reversed - voided)。 */
    static BigDecimal openOf(FundRepaymentItemDO it) {
        return FundSupport.maxZero(FundSupport.nz(it.getAmount())
                .subtract(FundSupport.nz(it.getConfirmedAmount()))
                .add(FundSupport.nz(it.getReversedAmount()))
                .subtract(FundSupport.nz(it.getVoidedAmount())));
    }

    /** FIFO 次序：(repayment_id ASC, item.id ASC)。 */
    static List<FundRepaymentItemDO> sorted(List<FundRepaymentItemDO> items) {
        List<FundRepaymentItemDO> out = new ArrayList<>(items);
        out.sort(Comparator
                .comparing(FundRepaymentItemDO::getRepaymentId, Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(FundRepaymentItemDO::getId, Comparator.nullsFirst(Comparator.naturalOrder())));
        return out;
    }

    /** 按 FIFO 把 D 分配到 open_i，只返回份额 > 0 的 item。 */
    static Map<Long, BigDecimal> allocate(List<FundRepaymentItemDO> items, BigDecimal d) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        if (d == null || d.compareTo(BigDecimal.ZERO) <= 0) return out;
        BigDecimal remain = d;
        for (FundRepaymentItemDO it : sorted(items)) {
            BigDecimal open = openOf(it);
            if (open.compareTo(BigDecimal.ZERO) <= 0) continue;
            BigDecimal take = open.min(remain);
            if (it.getId() != null) out.merge(it.getId(), take, BigDecimal::add);
            remain = remain.subtract(take);
            if (remain.compareTo(BigDecimal.ZERO) <= 0) break;
        }
        return out;
    }

    /** 每个 item 的冲突份额（含 0），供逐 item 计算 pending_i = open_i - conflict_i。 */
    static Map<Long, BigDecimal> conflictsByItem(List<FundRepaymentItemDO> items, BigDecimal d) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        for (FundRepaymentItemDO it : items) {
            if (it.getId() != null) out.put(it.getId(), BigDecimal.ZERO);
        }
        out.putAll(allocate(items, d));
        return out;
    }

    /**
     * 按同一 FIFO 次序 (repayment_id ASC, item.id ASC) 把 D 分配到调用方给出的 open_i（as-of 场景：
     * open_i 由事件重算而非 item 当前列）。只返回份额 > 0 的 item。
     */
    static Map<Long, BigDecimal> allocateByOpen(List<FundRepaymentItemDO> items,
                                                Map<Long, BigDecimal> openById, BigDecimal d) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        if (d == null || d.compareTo(BigDecimal.ZERO) <= 0) return out;
        BigDecimal remain = d;
        for (FundRepaymentItemDO it : sorted(items)) {
            BigDecimal open = it.getId() == null || openById == null ? null : openById.get(it.getId());
            open = open == null ? BigDecimal.ZERO : open;
            if (open.compareTo(BigDecimal.ZERO) <= 0) continue;
            BigDecimal take = open.min(remain);
            if (it.getId() != null) out.merge(it.getId(), take, BigDecimal::add);
            remain = remain.subtract(take);
            if (remain.compareTo(BigDecimal.ZERO) <= 0) break;
        }
        return out;
    }
}
