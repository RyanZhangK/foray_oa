package cn.iocoder.yudao.module.foray.procurement.enums;

/**
 * 采购资金状态 / 业务类型常量。
 */
public interface FundConstants {

    // 采购批次
    String PURCHASE_ACTIVE = "ACTIVE";
    String PURCHASE_CANCELLED = "CANCELLED";

    // 来源/支付方式
    String SOURCE_PERSONAL = "PERSONAL";
    String SOURCE_PUBLIC = "PUBLIC";
    String PAY_MIXED = "MIXED";

    // 归还/应退返还状态
    String PENDING_CONFIRM = "PENDING_CONFIRM";
    String PARTIAL_CONFIRM = "PARTIAL_CONFIRM";
    String OBJECTED = "OBJECTED";
    String VOIDED = "VOIDED";
    String REVERSED = "REVERSED";
    String CONFIRMED = "CONFIRMED";

    // 指定状态
    String DESIGNATION_ACTIVE = "ACTIVE";
    String DESIGNATION_REPLACED = "REPLACED";
    String DESIGNATION_REVOKED = "REVOKED";

    // 对账
    String RECONCILE_OPEN = "OPEN";
    String RECONCILE_CONFIRMED = "CONFIRMED";
    String RECONCILE_CANCELLED = "CANCELLED";
    String RECEIVABLE = "RECEIVABLE";
    String REFUND_CONFLICT = "REFUND_CONFLICT";

    // 流水业务类型
    String BIZ_PURCHASE_REGISTERED = "PURCHASE_REGISTERED";
    String BIZ_PAYMENT_REGISTERED = "PAYMENT_REGISTERED";
    String BIZ_PURCHASE_CANCELLED = "PURCHASE_CANCELLED";
    String BIZ_REPAYMENT_REGISTERED = "REPAYMENT_REGISTERED";
    String BIZ_REPAYMENT_CONFIRMED = "REPAYMENT_CONFIRMED";
    String BIZ_REPAYMENT_OBJECTED = "REPAYMENT_OBJECTED";
    String BIZ_REPAYMENT_OBJECTION_WITHDRAWN = "REPAYMENT_OBJECTION_WITHDRAWN";
    String BIZ_REPAYMENT_VOIDED = "REPAYMENT_VOIDED";
    String BIZ_REFUND_REGISTERED = "REFUND_REGISTERED";
    String BIZ_RECONCILE_CREATED = "RECONCILE_CREATED";
    String BIZ_RECONCILE_RESOLVED = "RECONCILE_RESOLVED";
    String BIZ_RECEIVABLE_RETURN_REGISTERED = "RECEIVABLE_RETURN_REGISTERED";
    String BIZ_RECEIVABLE_RETURN_CONFIRMED = "RECEIVABLE_RETURN_CONFIRMED";
    String BIZ_RECEIVABLE_RETURN_VOIDED = "RECEIVABLE_RETURN_VOIDED";
    String BIZ_REVERSAL = "REVERSAL";

    // 角色编号
    Long ROLE_FINANCE = 25701L;
    String ROLE_CODE_FINANCE = "foray_finance";

    // 权限码
    String PERM_PAYMENT_REGISTER = "foray:procurement:payment:register";
    String PERM_ADVANCE_QUERY = "foray:procurement:advance:query";
    String PERM_REPAYMENT_QUERY = "foray:procurement:repayment:query";
    String PERM_REPAYMENT_CREATE = "foray:procurement:repayment:create";
    String PERM_REPAYMENT_VOID = "foray:procurement:repayment:void";
    String PERM_REFUND_QUERY = "foray:procurement:refund:query";
    String PERM_REFUND_CREATE = "foray:procurement:refund:create";
    String PERM_RECONCILE_QUERY = "foray:procurement:reconcile:query";
    String PERM_RECONCILE_RESOLVE = "foray:procurement:reconcile:resolve";
    String PERM_LEDGER_QUERY = "foray:procurement:ledger:query";
    String PERM_LEDGER_REVERSE = "foray:procurement:ledger:reverse";
    String PERM_STATS_QUERY = "foray:procurement:stats:query";
    String PERM_STATS_EXPORT = "foray:procurement:stats:export";
    String PERM_ATTACHMENT_UPLOAD = "foray:procurement:attachment:upload";
    String PERM_ATTACHMENT_DOWNLOAD = "foray:procurement:attachment:download";
    String PERM_PURCHASE_CANCEL = "foray:procurement:purchase:cancel";
    String PERM_RECEIVABLE_RETURN_CREATE = "foray:procurement:receivable:return:create";
    String PERM_RECEIVABLE_RETURN_CONFIRM = "foray:procurement:receivable:return:confirm";
    String PERM_RECEIVABLE_RETURN_VOID = "foray:procurement:receivable:return:void";
    String PERM_RECEIVABLE_RETURN_QUERY = "foray:procurement:receivable:return:query";
    String PERM_PURCHASER_DESIGNATE = "foray:procurement:purchaser:designate";

    // 凭证业务类型
    String VOUCHER_PURCHASE = "PURCHASE";
    String VOUCHER_REPAYMENT = "REPAYMENT";
    String VOUCHER_REFUND = "REFUND";
    String VOUCHER_RECEIVABLE_RETURN = "RECEIVABLE_RETURN";
    String VOUCHER_REVERSAL = "REVERSAL";
    String VOUCHER_RECONCILE = "RECONCILE";

}
