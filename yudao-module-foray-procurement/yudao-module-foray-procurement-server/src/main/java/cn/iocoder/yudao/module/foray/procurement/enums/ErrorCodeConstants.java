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

}