package cn.iocoder.yudao.module.foray.procurement.dal.mysql.fund;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 采购资金聚合查询（只读，金额均按有效值计算）。
 */
@Mapper
public interface FundQueryMapper {

    @Select("SELECT COALESCE(SUM(amount - reversed_amount), 0) FROM foray_procurement_payment WHERE deleted = 0 AND tenant_id = #{tenantId} AND application_id = #{applicationId}")
    BigDecimal sumPaymentEffectiveByApplication(@Param("applicationId") Long applicationId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - reversed_amount), 0) FROM foray_procurement_payment WHERE deleted = 0 AND tenant_id = #{tenantId} AND purchase_id = #{purchaseId}")
    BigDecimal sumPaymentEffectiveByPurchase(@Param("purchaseId") Long purchaseId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - reversed_amount), 0) FROM foray_procurement_payment WHERE deleted = 0 AND tenant_id = #{tenantId} AND purchase_id = #{purchaseId} AND payer_user_id = #{payerUserId} AND source_type = 'PERSONAL'")
    BigDecimal sumPaymentEffectiveByPurchaseAndPayer(@Param("purchaseId") Long purchaseId, @Param("payerUserId") Long payerUserId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(ri.amount - ri.reversed_amount), 0) FROM foray_procurement_refund_item ri INNER JOIN foray_procurement_refund r ON r.id = ri.refund_id WHERE ri.deleted = 0 AND ri.tenant_id = #{tenantId} AND r.deleted = 0 AND ri.payment_id = #{paymentId}")
    BigDecimal sumRefundEffectiveByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(ri.amount - ri.reversed_amount), 0) FROM foray_procurement_refund_item ri INNER JOIN foray_procurement_refund r ON r.id = ri.refund_id WHERE ri.deleted = 0 AND ri.tenant_id = #{tenantId} AND r.deleted = 0 AND r.application_id = #{applicationId}")
    BigDecimal sumRefundEffectiveByApplication(@Param("applicationId") Long applicationId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(ri.amount - ri.reversed_amount), 0) FROM foray_procurement_refund_item ri WHERE ri.deleted = 0 AND ri.tenant_id = #{tenantId} AND ri.application_id = #{applicationId} AND ri.payer_user_id = #{payerUserId} AND ri.source_type = 'PERSONAL'")
    BigDecimal sumRefundEffectiveByApplicationAndPayer(@Param("applicationId") Long applicationId, @Param("payerUserId") Long payerUserId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - reversed_amount), 0) FROM foray_procurement_refund_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND payment_id = #{paymentId} AND source_type = 'PERSONAL'")
    BigDecimal sumRefundEffectivePersonalByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(confirmed_amount - reversed_amount), 0) FROM foray_procurement_repayment_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND payment_id = #{paymentId}")
    BigDecimal sumConfirmedByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(confirmed_amount - reversed_amount), 0) FROM foray_procurement_repayment_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND repayment_id = #{repaymentId}")
    BigDecimal sumConfirmedByRepayment(@Param("repaymentId") Long repaymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - confirmed_amount + reversed_amount - voided_amount), 0) FROM foray_procurement_repayment_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND payment_id = #{paymentId}")
    BigDecimal sumOpenByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - confirmed_amount + reversed_amount - voided_amount), 0) FROM foray_procurement_repayment_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND repayment_id = #{repaymentId}")
    BigDecimal sumOpenByRepayment(@Param("repaymentId") Long repaymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(confirmed_amount - reversed_amount), 0) FROM foray_procurement_receivable_return_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND payment_id = #{paymentId}")
    BigDecimal sumReturnConfirmedByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - confirmed_amount - voided_amount), 0) FROM foray_procurement_receivable_return_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND payment_id = #{paymentId}")
    BigDecimal sumReturnOpenByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(i.amount), 0) FROM foray_procurement_receivable_return_item i INNER JOIN foray_procurement_receivable_return h ON h.id = i.return_id WHERE i.deleted = 0 AND i.tenant_id = #{tenantId} AND h.deleted = 0 AND i.payment_id = #{paymentId} AND h.status = 'PENDING_CONFIRM'")
    BigDecimal sumInFlightReturnByPayment(@Param("paymentId") Long paymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - confirmed_amount + reversed_amount - voided_amount), 0) FROM foray_procurement_repayment_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND repayment_id = #{repaymentId}")
    BigDecimal sumRepaymentRemaining(@Param("repaymentId") Long repaymentId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount - reversed_amount), 0) FROM foray_procurement_refund_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND refund_id = #{refundId}")
    BigDecimal sumRefundItemEffectiveByRefund(@Param("refundId") Long refundId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(reversed_amount), 0) FROM foray_procurement_fund_ledger WHERE deleted = 0 AND tenant_id = #{tenantId} AND biz_type = 'REVERSAL' AND reversal_of_id = #{entryId}")
    BigDecimal sumReversedOfEntry(@Param("entryId") Long entryId, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount), 0) FROM foray_procurement_payment WHERE deleted = 0 AND tenant_id = #{tenantId} AND paid_at >= #{start} AND paid_at < #{end}")
    BigDecimal sumPaidBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(amount), 0) FROM foray_procurement_refund_item WHERE deleted = 0 AND tenant_id = #{tenantId} AND create_time >= #{start} AND create_time < #{end}")
    BigDecimal sumRefundBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(CASE WHEN p.source_type = 'PERSONAL' THEN p.amount ELSE 0 END), 0) FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at >= #{start} AND p.paid_at < #{end}")
    BigDecimal sumPersonalPaidBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(CASE WHEN p.source_type = 'PUBLIC' THEN p.amount ELSE 0 END), 0) FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at >= #{start} AND p.paid_at < #{end}")
    BigDecimal sumPublicPaidBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(CASE WHEN ri.source_type = 'PERSONAL' THEN ri.amount ELSE 0 END), 0) FROM foray_procurement_refund_item ri WHERE ri.deleted = 0 AND ri.tenant_id = #{tenantId} AND ri.create_time >= #{start} AND ri.create_time < #{end}")
    BigDecimal sumPersonalRefundBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(CASE WHEN ri.source_type = 'PUBLIC' THEN ri.amount ELSE 0 END), 0) FROM foray_procurement_refund_item ri WHERE ri.deleted = 0 AND ri.tenant_id = #{tenantId} AND ri.create_time >= #{start} AND ri.create_time < #{end}")
    BigDecimal sumPublicRefundBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(p.amount - p.reversed_amount), 0) FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at >= #{start} AND p.paid_at < #{end}")
    BigDecimal sumEffectivePaidBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COALESCE(SUM(ri.amount - ri.reversed_amount), 0) FROM foray_procurement_refund_item ri WHERE ri.deleted = 0 AND ri.tenant_id = #{tenantId} AND ri.create_time >= #{start} AND ri.create_time < #{end}")
    BigDecimal sumEffectiveRefundBetween(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT COUNT(*) FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at <= #{end} AND (p.amount - p.reversed_amount) > 0")
    long countEffectivePaymentsUntil(@Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT p.payer_user_id AS payerUserId, p.payer_name AS payerName, COALESCE(SUM(p.amount - p.reversed_amount), 0) AS amount, COUNT(*) AS cnt FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.source_type = 'PERSONAL' AND p.paid_at >= #{start} AND p.paid_at < #{end} GROUP BY p.payer_user_id, p.payer_name")
    List<Map<String, Object>> breakdownByMember(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT p.payer_dept_id AS deptId, p.payer_dept_name AS deptName, COALESCE(SUM(p.amount - p.reversed_amount), 0) AS amount, COUNT(*) AS cnt FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at >= #{start} AND p.paid_at < #{end} GROUP BY p.payer_dept_id, p.payer_dept_name")
    List<Map<String, Object>> breakdownByDept(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT p.source_type AS sourceType, COALESCE(SUM(p.amount - p.reversed_amount), 0) AS amount, COUNT(*) AS cnt FROM foray_procurement_payment p WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at >= #{start} AND p.paid_at < #{end} GROUP BY p.source_type")
    List<Map<String, Object>> breakdownBySource(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

    @Select("SELECT a.category1 AS category, COALESCE(SUM(p.amount - p.reversed_amount), 0) AS amount, COUNT(*) AS cnt FROM foray_procurement_payment p INNER JOIN foray_procurement_application a ON a.id = p.application_id WHERE p.deleted = 0 AND p.tenant_id = #{tenantId} AND p.paid_at >= #{start} AND p.paid_at < #{end} GROUP BY a.category1")
    List<Map<String, Object>> breakdownByCategory(@Param("start") java.time.LocalDateTime start, @Param("end") java.time.LocalDateTime end, @Param("tenantId") Long tenantId);

}
