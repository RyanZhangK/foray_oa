package cn.foray.oa.server.enums;

import cn.iocoder.yudao.framework.common.exception.ErrorCode;

/**
 * Foray 核心业务的错误码。
 *
 * <p>错误码区段约定：yudao 官方按模块分段（system 1-001-000-000、infra 1-002-000-000 …），
 * Foray 自建业务统一占用 {@code 1_100_000_000} 起的新段，避免与官方段冲突。
 * 段内再按子域分：
 * <ul>
 *   <li>1_100_001_000 ~ 1_100_001_999：项目</li>
 *   <li>1_100_002_000 ~ 1_100_002_999：事项</li>
 *   <li>1_100_003_000 ~ 1_100_003_999：里程碑</li>
 *   <li>1_100_004_000 ~ 1_100_004_999：日程</li>
 *   <li>1_100_005_000 ~ 1_100_005_999：物资采购</li>
 *   <li>1_100_007_0xx：迁移与数据质量</li>
 *   <li>1_100_009_0xx：通用（数据权限、参数）</li>
 *   <li>1_100_009_1xx：飞书登录</li>
 * </ul>
 *
 * <p>为什么不用 {@code GlobalErrorCodeConstants.NOT_FOUND}：那会让前端无法区分
 * 「项目不存在」与「事项不存在」，也就无法做针对性提示。
 */
public interface ForayErrorCodeConstants {

    // ========== 通用 1_100_009_0xx ==========
    ErrorCode NO_DATA_PERMISSION = new ErrorCode(1_100_009_001, "无权访问该组的数据");
    ErrorCode WRITE_FORBIDDEN = new ErrorCode(1_100_009_002, "当前角色对该数据只有只读权限");

    // ========== 飞书登录 1_100_009_1xx ==========
    ErrorCode FEISHU_UNAVAILABLE = new ErrorCode(1_100_009_101, "飞书登录不可用（凭据未配置且 mock 未启用）");
    ErrorCode FEISHU_STATE_MISSING = new ErrorCode(1_100_009_102, "登录校验未通过：state 缺失，请重新发起飞书登录");
    ErrorCode FEISHU_STATE_INVALID = new ErrorCode(1_100_009_103, "登录校验未通过：state 无效或已被使用，请重新发起飞书登录");
    ErrorCode FEISHU_STATE_EXPIRED = new ErrorCode(1_100_009_104, "登录校验未通过：state 已过期，请重新发起飞书登录");

    // ========== 项目 1_100_001_0xx ==========
    ErrorCode PROJECT_NOT_EXISTS = new ErrorCode(1_100_001_001, "项目不存在");
    ErrorCode PROJECT_NAME_DUPLICATE = new ErrorCode(1_100_001_002, "项目名称已存在");
    ErrorCode PROJECT_PLAN_DATE_INVALID = new ErrorCode(1_100_001_003, "计划结束日期不能早于计划开始日期");

    // ========== 事项 1_100_002_0xx ==========
    ErrorCode TASK_NOT_EXISTS = new ErrorCode(1_100_002_001, "事项不存在");
    ErrorCode TASK_DUE_PRECISION_INVALID = new ErrorCode(1_100_002_002, "截止时间精度取值非法");
    ErrorCode TASK_DUE_DATE_REQUIRED = new ErrorCode(1_100_002_003, "纯日期精度必须填写截止日期");
    ErrorCode TASK_ALREADY_ACCEPTED = new ErrorCode(1_100_002_005, "该事项已验收通过，不能重复验收");
    ErrorCode TASK_ACCEPT_RESULT_INVALID = new ErrorCode(1_100_002_006, "验收结论只能是 1通过 / 2退回 / 3取消");
    ErrorCode TASK_BLOCKER_NOTE_REQUIRED = new ErrorCode(1_100_002_007, "置为「受阻」时必须填写阻塞说明");
    /**
     * 同一事项已有在跑的验收流程时再次发起。
     *
     * <p>没有这道闸的时候，队员连点两次就会给组长造出两条一模一样的待办，
     * 组长批完第一条、第二条还在 —— 顺序不再有意义，且批完之后没有任何业务动作可做
     * （实测踩到过：事项 32 的待办里积了两条同名记录）。
     */
    ErrorCode TASK_ACCEPT_IN_PROGRESS = new ErrorCode(1_100_002_008, "该事项已有验收流程在走，等组长处理完再发起");

    // ========== 里程碑 1_100_003_0xx ==========
    ErrorCode MILESTONE_NOT_EXISTS = new ErrorCode(1_100_003_001, "里程碑不存在");
    ErrorCode MILESTONE_TARGET_REQUIRED = new ErrorCode(1_100_003_002, "里程碑必须填写目标时间");

    // ========== 日程 1_100_004_0xx ==========
    ErrorCode SCHEDULE_NOT_EXISTS = new ErrorCode(1_100_004_001, "日程不存在");
    ErrorCode SCHEDULE_TIME_INVALID = new ErrorCode(1_100_004_002, "日程结束时间不能早于开始时间");
    ErrorCode SCHEDULE_GROUP_REQUIRED = new ErrorCode(1_100_004_006, "日程至少要归属一个组，否则没有组员能看到它");

    // ========== 物资采购 1_100_005_0xx ==========
    ErrorCode PROCUREMENT_NOT_EXISTS = new ErrorCode(1_100_005_001, "采购单不存在");
    ErrorCode PROCUREMENT_CODE_DUPLICATE = new ErrorCode(1_100_005_002, "采购编号已存在");
    ErrorCode PROCUREMENT_CATEGORY_INVALID = new ErrorCode(1_100_005_003, "一级分类不在可选项里");
    ErrorCode PROCUREMENT_SEASON_INVALID = new ErrorCode(1_100_005_004, "赛季不在可选项里");
    ErrorCode PROCUREMENT_LEADER_APPROVAL_FORBIDDEN =
            new ErrorCode(1_100_005_005, "组长批复列只有组长可改");
    ErrorCode PROCUREMENT_AMOUNT_INVALID = new ErrorCode(1_100_005_006, "单价或数量非法");
    ErrorCode PROCUREMENT_FILE_KIND_INVALID = new ErrorCode(1_100_005_007, "附件类型只能是 1 图片补充 / 2 发票文件");
    ErrorCode PROCUREMENT_GROUP_REQUIRED = new ErrorCode(1_100_005_008, "采购单至少归属一个组");
    ErrorCode PROCUREMENT_ALREADY_APPROVED = new ErrorCode(1_100_005_009, "该采购单已提前批复过");
    ErrorCode PROCUREMENT_APPROVE_RESULT_INVALID =
            new ErrorCode(1_100_005_010, "批复结论只能是 1通过 / 2退回 / 3取消");
    /** 发票：按主键找不到记录。写在这里而不是 Invoice 自己的常量类，是为了让错误码集中在一处。 */
    ErrorCode PROCUREMENT_INVOICE_NOT_EXISTS = new ErrorCode(1_100_005_011, "发票不存在");

    // ========== 考勤与值日 1_100_006_0xx ==========
    ErrorCode ATTENDANCE_ALREADY_CHECKED_IN = new ErrorCode(1_100_006_001, "今天已签到，请先签退");
    ErrorCode ATTENDANCE_NOT_CHECKED_IN = new ErrorCode(1_100_006_002, "尚未签到，无法签退");
    ErrorCode ATTENDANCE_LEAVE_DATE_OUT_OF_RANGE =
            new ErrorCode(1_100_006_003, "请假日期超出可登记范围");
    ErrorCode ATTENDANCE_LEAVE_KIND_INVALID = new ErrorCode(1_100_006_004, "请假类型只能是 1事假 / 2病假 / 3公出 / 4其他");
    ErrorCode ATTENDANCE_DUTY_MODE_INVALID =
            new ErrorCode(1_100_006_005, "值日登记必须在「按日期」与「按星期」中二选一");
    ErrorCode ATTENDANCE_DUTY_PERSON_REQUIRED = new ErrorCode(1_100_006_006, "值日登记至少填写一名值日人员");
    ErrorCode ATTENDANCE_DUTY_NOT_EXISTS = new ErrorCode(1_100_006_007, "值日登记不存在");
    ErrorCode ATTENDANCE_USER_NOT_IN_SCOPE = new ErrorCode(1_100_006_008, "目标人员不在可见范围内");
    // ========== 考勤与值日 1-100-006-009 ~ 011 ==========
    /**
     * 值日人员必须是本队在职成员。
     *
     * <p>值日表会出现在每个人的周视图里，把队外账号（或已离职的人）排进去等于给全队派了一个查不到人的岗。
     */
    ErrorCode ATTENDANCE_DUTY_USER_NOT_IN_TEAM = new ErrorCode(1_100_006_009, "值日人员必须是本队在职成员");
    /**
     * 同一人不可能同时值两天：按星期登记时，同一个人重复出现只保留一次。
     */
    ErrorCode ATTENDANCE_DUTY_USER_DUPLICATED = new ErrorCode(1_100_006_010, "同一名值日人员不能重复登记");
    /**
     * 值日表的手动补算入口：只接受已经结束的周。
     */
    ErrorCode ATTENDANCE_SETTLE_WEEK_NOT_FINISHED = new ErrorCode(1_100_006_011, "只能结算已经结束的周");

    // ========== 迁移与数据质量 1_100_007_0xx ==========
    /**
     * 旧记录在迁移期间被改过（checksum 与上次登记的不一致）。
     *
     * <p>这不是致命错误：迁移会保留原来的映射并在 {@code foray_migration_issue} 里登记
     * {@code kind = checksum_drift}，由人决定是重新迁一遍还是接受现状。
     * 只有整表行数不守恒才中止批次。
     */
    ErrorCode MIGRATION_ROW_COUNT_MISMATCH =
            new ErrorCode(1_100_007_001, "迁移行数不守恒：成功数 + 丢弃数 ≠ 源记录数");
    /**
     * 同一批次里某张旧表的源记录数出现了重复 id，说明导出文件本身有问题。
     */
    ErrorCode MIGRATION_DUPLICATE_LEGACY_ID =
            new ErrorCode(1_100_007_002, "导出数据里存在重复的旧记录 id");
    /**
     * 迁移批次号非法：只允许字母、数字、下划线和短横线，长度不超过 32。
     */
    ErrorCode MIGRATION_BATCH_NO_INVALID =
            new ErrorCode(1_100_007_003, "迁移批次号只能包含字母、数字、下划线与短横线，且不超过 32 位");
    /**
     * 迁移顺序错误：调用方跳过了前置表（例如 tasks 之前没迁 projects）。
     */
    ErrorCode MIGRATION_ORDER_INVALID =
            new ErrorCode(1_100_007_004, "迁移顺序错误：必须先迁移前置表");

    /**
     * 签认必须写明处理说明：签认会把条目从收口清单里划掉，
     * 没有理由的签认等于把「差异清单已逐条签认」这句话变成空话。
     */
    ErrorCode MIGRATION_RESOLVE_NOTE_REQUIRED =
            new ErrorCode(1_100_007_005, "签认迁移条目时必须写明处理说明");

}