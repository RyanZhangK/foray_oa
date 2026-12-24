package cn.iocoder.yudao.module.foray.procurement.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * Foray 采购模块错误码
 *
 * ### 模块 error code 段：1-020-xxx-xxx
 *
 * 采购模块：1020 编码段，后续 foray 其它模块顺延
 *
 * @author foray
 */
public interface ErrorCodeConstants {

    // ========== 采购申请 1-020-000-000 ==========
    ErrorCode APPLICATION_NOT_EXISTS = new ErrorCode(1_020_000_001, "采购申请不存在");
    ErrorCode APPLICATION_UPDATE_FAIL_SUBMITTED = new ErrorCode(1_020_000_002, "采购申请[{}]已提交，不允许修改");
    ErrorCode APPLICATION_DELETE_FAIL_SUBMITTED = new ErrorCode(1_020_000_003, "采购申请[{}]已提交，不允许删除");
    ErrorCode APPLICATION_NO_DUPLICATE = new ErrorCode(1_020_000_004, "采购编号[{}]已存在");
    ErrorCode APPLICATION_ITEM_EMPTY = new ErrorCode(1_020_000_005, "采购申请[{}]至少要有一条明细");
    ErrorCode APPLICATION_ITEM_NOT_EXISTS = new ErrorCode(1_020_000_006, "采购明细不存在");
    ErrorCode APPLICATION_ITEM_QUANTITY_OVERFLOW = new ErrorCode(1_020_000_007, "采购数量精度超过 4 位小数，或者超过上限：{}");
    ErrorCode APPLICATION_ITEM_QUANTITY_INVALID = new ErrorCode(1_020_000_008, "采购明细数量必须大于 0");
    ErrorCode APPLICATION_ITEM_AMOUNT_OVERFLOW = new ErrorCode(1_020_000_009, "采购明细金额超过 decimal(18,2) 上限");
    ErrorCode APPLICATION_TOTAL_AMOUNT_OVERFLOW = new ErrorCode(1_020_000_010, "采购申请合计金额超过 decimal(18,2) 上限");
    ErrorCode APPLICATION_SEASON_INVALID = new ErrorCode(1_020_000_011, "采购申请的赛季不能为空");
    ErrorCode APPLICATION_CATEGORY_INVALID = new ErrorCode(1_020_000_012, "采购申请的一级分类[{}]不合法");

    // ========== 采购申请 ==========
    ErrorCode APPLICATION_SUBMIT_STATUS_INVALID = new ErrorCode(1_020_000_020, "采购申请[{}]当前状态[{}]不允许提交审批");
    ErrorCode APPLICATION_SUBMIT_PROCESS_EXISTS = new ErrorCode(1_020_000_021, "采购申请[{}]已经发起过审批流程，请勿重复提交");
    ErrorCode APPLICATION_SUBMIT_BPM_ERROR = new ErrorCode(1_020_000_022, "采购申请[{}]发起审批流程失败：{}");
    ErrorCode APPLICATION_CANCEL_STATUS_INVALID = new ErrorCode(1_020_000_023, "采购申请[{}]当前状态[{}]不允许取消");
    ErrorCode APPLICATION_CANCEL_BPM_ERROR = new ErrorCode(1_020_000_024, "采购申请[{}]取消审批流程失败：{}");
    ErrorCode APPLICATION_CALLBACK_STATUS_INVALID = new ErrorCode(1_020_000_025, "采购申请[{}]当前状态[{}]不接受审批结果回写");
    ErrorCode APPLICATION_PROCESS_INSTANCE_NOT_MATCH = new ErrorCode(1_020_000_026, "采购申请的流程实例不匹配，请勿伪造审批结果");
    ErrorCode APPLICATION_UPDATE_FAIL_APPROVING = new ErrorCode(1_020_000_027, "采购申请[{}]正在审批中，请先取消审批再修改");
    ErrorCode APPLICATION_NOT_OWNER = new ErrorCode(1_020_000_028, "无权操作他人的采购申请");

    // ========== 采购编号 ==========
    ErrorCode CODE_SEQ_NOT_EXISTS = new ErrorCode(1_020_000_030, "采购编号流水号[{}]不存在");

    // ========== 采购发票 ==========
    ErrorCode INVOICE_NOT_EXISTS = new ErrorCode(1_020_000_040, "采购发票不存在");
    ErrorCode INVOICE_NOT_BELONG_APPLICATION = new ErrorCode(1_020_000_041, "采购发票不属于该采购申请");
    ErrorCode INVOICE_UPLOAD_EMPTY = new ErrorCode(1_020_000_042, "发票文件不能为空");
    ErrorCode INVOICE_UPLOAD_CONTENT_TYPE_INVALID = new ErrorCode(1_020_000_043, "发票文件类型[{}]不支持，仅允许 pdf / jpg / png");
    ErrorCode INVOICE_UPLOAD_SIZE_EXCEED = new ErrorCode(1_020_000_044, "发票文件大小不能超过 {} MB");
    ErrorCode INVOICE_UPLOAD_FAIL = new ErrorCode(1_020_000_045, "发票文件上传失败");
    ErrorCode INVOICE_DOWNLOAD_FILE_GET_FAIL = new ErrorCode(1_020_000_046, "发票文件读取失败");
    ErrorCode INVOICE_PERMISSION_DENY = new ErrorCode(1_020_000_047, "无权访问该采购发票");
    ErrorCode INVOICE_DELETE_STATUS_INVALID = new ErrorCode(1_020_000_048, "采购申请[{}]已进入审批或已完成，不允许变更发票");
    ErrorCode INVOICE_ID_EQUALS_APPLICATION_NEED = new ErrorCode(1_020_000_049, "发票编号不能与采购申请编号相同");
    ErrorCode INVOICE_UPDATE_FAIL_NOT_OWNER = new ErrorCode(1_020_000_050, "无权操作他人的发票");
    ErrorCode INVOICE_APPLICATION_ID_REQUIRED = new ErrorCode(1_020_000_051, "缺少采购申请编号，无权查询全部发票");

    // ========== 采购审批人 ==========
    ErrorCode APPLICATION_NO_DEPT_LEADER = new ErrorCode(1_020_000_052, "采购申请[{}]未找到部门负责人，无法发起审批");

    // ========== 采购资金 OA25–29 1-020-000-1xx ==========
    ErrorCode FUND_APPLICATION_NOT_EXISTS = new ErrorCode(1_020_000_100, "采购申请不存在");
    ErrorCode FUND_APPLICATION_NOT_APPROVED = new ErrorCode(1_020_000_101, "采购申请未批准或状态不允许");
    ErrorCode FUND_PURCHASE_EXCEEDS_APPROVED = new ErrorCode(1_020_000_102, "登记金额超过申请可登记额度");
    ErrorCode FUND_PAYMENT_METHOD_MISMATCH = new ErrorCode(1_020_000_103, "支付方式与支付组成不一致");
    ErrorCode FUND_PAYMENT_SUM_MISMATCH = new ErrorCode(1_020_000_104, "支付金额合计不一致");
    ErrorCode FUND_PAYMENT_AMOUNT_INVALID = new ErrorCode(1_020_000_105, "支付金额不合法");
    ErrorCode FUND_SOURCE_TYPE_INVALID = new ErrorCode(1_020_000_106, "支付来源类型不合法");
    ErrorCode FUND_PUBLIC_PAYER_FORBIDDEN = new ErrorCode(1_020_000_107, "公费支付不得指定付款人");
    ErrorCode FUND_PERSONAL_PAYER_REQUIRED = new ErrorCode(1_020_000_108, "个人垫付必须指定付款人");
    ErrorCode FUND_PAYER_NOT_EXISTS = new ErrorCode(1_020_000_109, "付款人不存在");
    ErrorCode FUND_PAYER_DISABLED = new ErrorCode(1_020_000_110, "付款人已禁用");
    ErrorCode FUND_PURCHASER_DISABLED = new ErrorCode(1_020_000_111, "实际采购人已禁用");
    ErrorCode FUND_PAYER_MISMATCH = new ErrorCode(1_020_000_112, "付款人信息不一致");
    ErrorCode FUND_REPAYMENT_NOT_EXISTS = new ErrorCode(1_020_000_113, "归还登记不存在");
    ErrorCode FUND_REPAYMENT_PAYMENT_NOT_PERSONAL = new ErrorCode(1_020_000_114, "归还明细对应支付不是个人垫付");
    ErrorCode FUND_REPAYMENT_PAYER_MISMATCH = new ErrorCode(1_020_000_115, "归还明细付款人与登记付款人不一致");
    ErrorCode FUND_REPAYMENT_TOTAL_MISMATCH = new ErrorCode(1_020_000_116, "归还金额合计不一致");
    ErrorCode FUND_REPAYMENT_EXCEEDS_AVAILABLE = new ErrorCode(1_020_000_117, "归还金额超过可归还金额");
    ErrorCode FUND_REPAYMENT_PAYER_DISABLED = new ErrorCode(1_020_000_118, "归还登记付款人已禁用");
    ErrorCode FUND_REPAYMENT_STATUS_CONFLICT = new ErrorCode(1_020_000_119, "归还状态不允许该操作");
    ErrorCode FUND_REPAYMENT_NO_CONFIRMABLE = new ErrorCode(1_020_000_120, "没有可确认的归还金额");
    ErrorCode FUND_REPAYMENT_NO_OPEN_AMOUNT = new ErrorCode(1_020_000_121, "归还明细已无未结金额");
    ErrorCode FUND_REPAYMENT_VOIDED = new ErrorCode(1_020_000_122, "归还登记已作废");
    ErrorCode FUND_REPAYMENT_ITEM_DUPLICATE = new ErrorCode(1_020_000_123, "归还明细支付重复");
    ErrorCode FUND_REPAYMENT_ITEMS_EMPTY = new ErrorCode(1_020_000_124, "归还明细不能为空");
    ErrorCode FUND_REFUND_NOT_EXISTS = new ErrorCode(1_020_000_125, "退款登记不存在");
    ErrorCode FUND_REFUND_EXCEEDS_REMAINING = new ErrorCode(1_020_000_126, "退款金额超过剩余可退金额");
    ErrorCode FUND_REFUND_SOURCE_MISMATCH = new ErrorCode(1_020_000_127, "退款来源类型不匹配");
    ErrorCode FUND_REFUND_TOTAL_MISMATCH = new ErrorCode(1_020_000_128, "退款金额合计不一致");
    ErrorCode FUND_REFUND_ALLOCATION_DUPLICATE = new ErrorCode(1_020_000_129, "退款分配支付重复");
    ErrorCode FUND_REFUND_APPLICATION_MISMATCH = new ErrorCode(1_020_000_130, "退款分配申请与申请不一致");
    ErrorCode FUND_REFUND_REASON_REQUIRED = new ErrorCode(1_020_000_131, "退款原因不能为空");
    ErrorCode FUND_RECONCILE_NOT_EXISTS = new ErrorCode(1_020_000_132, "对账记录不存在");
    ErrorCode FUND_RECONCILE_NOT_OPEN = new ErrorCode(1_020_000_133, "对账记录不是待处理状态");
    ErrorCode FUND_RECONCILE_ACTION_INVALID = new ErrorCode(1_020_000_134, "对账处理动作不合法");
    ErrorCode FUND_RECONCILE_AMOUNT_CONFLICT = new ErrorCode(1_020_000_135, "对账金额冲突");
    ErrorCode FUND_RECONCILE_REASON_REQUIRED = new ErrorCode(1_020_000_136, "对账处理原因不能为空");
    ErrorCode FUND_LEDGER_NOT_EXISTS = new ErrorCode(1_020_000_137, "资金流水不存在");
    ErrorCode FUND_LEDGER_REVERSE_UNSUPPORTED = new ErrorCode(1_020_000_138, "不支持冲销该流水");
    ErrorCode FUND_LEDGER_REVERSE_EXCEEDS = new ErrorCode(1_020_000_139, "冲销金额超过可冲销金额");
    ErrorCode FUND_LEDGER_REVERSE_CONFLICT = new ErrorCode(1_020_000_140, "冲销存在冲突");
    ErrorCode FUND_LEDGER_REASON_REQUIRED = new ErrorCode(1_020_000_141, "冲销原因不能为空");
    ErrorCode FUND_PURCHASE_NOT_EXISTS = new ErrorCode(1_020_000_142, "实际采购不存在");
    ErrorCode FUND_INVOICE_NOT_BELONG_APPLICATION = new ErrorCode(1_020_000_143, "发票不属于该采购申请");
    ErrorCode FUND_IDEMPOTENCY_CONFLICT = new ErrorCode(1_020_000_144, "幂等键冲突");
    ErrorCode FUND_IDEMPOTENCY_IN_PROGRESS = new ErrorCode(1_020_000_145, "幂等请求正在处理中");
    ErrorCode FUND_VOUCHER_NOT_EXISTS = new ErrorCode(1_020_000_146, "资金凭证不存在");
    ErrorCode FUND_VOUCHER_ALREADY_LINKED = new ErrorCode(1_020_000_147, "资金凭证已挂接");
    ErrorCode FUND_VOUCHER_BIZ_TYPE_MISMATCH = new ErrorCode(1_020_000_148, "资金凭证业务类型不匹配");
    ErrorCode FUND_VOUCHER_UPLOADER_MISMATCH = new ErrorCode(1_020_000_149, "资金凭证上传人不匹配");
    ErrorCode FUND_VOUCHER_FILE_INVALID = new ErrorCode(1_020_000_150, "资金凭证文件不合法");
    ErrorCode FUND_VOUCHER_TOO_LARGE = new ErrorCode(1_020_000_151, "资金凭证文件过大");
    ErrorCode FUND_VOUCHER_TYPE_NOT_ALLOWED = new ErrorCode(1_020_000_152, "资金凭证文件类型不支持");
    ErrorCode FUND_PARAM_INVALID = new ErrorCode(1_020_000_153, "参数不合法");
    ErrorCode FUND_DATE_RANGE_INVALID = new ErrorCode(1_020_000_154, "日期区间不合法");
    ErrorCode FUND_TIME_LIMIT_EXCEEDED = new ErrorCode(1_020_000_155, "时间范围超过限制");
    ErrorCode FUND_NOTIFY_FAILED = new ErrorCode(1_020_000_156, "通知发送失败");
    ErrorCode FUND_IDEMPOTENCY_KEY_REQUIRED = new ErrorCode(1_020_000_157, "缺少幂等键");
    ErrorCode FUND_PURCHASE_STATUS_CONFLICT = new ErrorCode(1_020_000_158, "采购批次状态不允许该操作");
    ErrorCode FUND_PAYMENT_NOT_EXISTS = new ErrorCode(1_020_000_160, "支付不存在");
    ErrorCode FUND_REFUND_REVERSAL_EXCEEDS_APPROVED = new ErrorCode(1_020_000_161, "退款冲销后将超过申请已批准金额");
    ErrorCode FUND_RECEIVABLE_RETURN_NOT_EXISTS = new ErrorCode(1_020_000_162, "应退返还登记不存在");
    ErrorCode FUND_RECEIVABLE_RETURN_STATUS_CONFLICT = new ErrorCode(1_020_000_163, "应退返还状态不允许该操作");
    ErrorCode FUND_RECEIVABLE_RETURN_EXCEEDS_RECEIVABLE = new ErrorCode(1_020_000_164, "返还金额超过可返还金额");
    ErrorCode FUND_RECEIVABLE_RETURN_CONFLICT = new ErrorCode(1_020_000_165, "应退返还存在冲突");
    ErrorCode FUND_RECEIVABLE_RETURN_ITEMS_EMPTY = new ErrorCode(1_020_000_166, "应退返还明细不能为空");
    ErrorCode FUND_RECEIVABLE_RETURN_ITEM_DUPLICATE = new ErrorCode(1_020_000_167, "应退返还明细支付重复");
    ErrorCode FUND_RECEIVABLE_RETURN_TOTAL_MISMATCH = new ErrorCode(1_020_000_168, "应退返还金额合计不一致");
    ErrorCode FUND_RECEIVABLE_RETURN_PAYER_MISMATCH = new ErrorCode(1_020_000_169, "应退返还付款人不一致");
    ErrorCode FUND_RECEIVABLE_RETURN_PAYER_DISABLED = new ErrorCode(1_020_000_170, "应退返还付款人已禁用");
    ErrorCode FUND_RECEIVABLE_RETURN_REASON_REQUIRED = new ErrorCode(1_020_000_171, "应退返还需要填写原因");
    ErrorCode FUND_RECEIVABLE_RETURN_AMOUNT_INVALID = new ErrorCode(1_020_000_172, "应退返还金额不合法");
    ErrorCode FUND_RECEIVABLE_RETURN_PAYMENT_NOT_PERSONAL = new ErrorCode(1_020_000_173, "应退返还明细对应支付不是个人垫付");
    ErrorCode FUND_RECEIVABLE_RETURN_VOUCHER_REQUIRED = new ErrorCode(1_020_000_174, "应退返还必须上传凭证");
    ErrorCode FUND_DESIGNATION_NOT_EXISTS = new ErrorCode(1_020_000_175, "采购人指定不存在");
    ErrorCode FUND_DESIGNATION_STATUS_CONFLICT = new ErrorCode(1_020_000_176, "采购人指定状态不允许该操作");
    ErrorCode FUND_DESIGNATION_REASON_REQUIRED = new ErrorCode(1_020_000_177, "采购人指定需要填写原因");
    ErrorCode FUND_DESIGNATION_PURCHASER_NOT_FOUND = new ErrorCode(1_020_000_178, "被指定采购人不存在");
    ErrorCode FUND_PURCHASE_APPLICATION_CLOSED = new ErrorCode(1_020_000_179, "采购申请已取消或已关闭");
    ErrorCode FUND_DESIGNATION_PURCHASER_NO_REGISTER = new ErrorCode(1_020_000_180, "被指定采购人没有实际采购登记权限");
}
