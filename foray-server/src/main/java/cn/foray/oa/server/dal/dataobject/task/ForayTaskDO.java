package cn.foray.oa.server.dal.dataobject.task;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Foray 事项 DO（表 {@code foray_task}）。
 *
 * <p>字段与 {@code docs/stage0-field-mapping.md} 2.2 节逐项对应。三处关键设计：
 * <ol>
 *   <li>{@code execStatus} 与 {@code acceptResult} 分开存：「执行到哪」与「验收过没过」互不覆盖，
 *       验收被退回不会把执行进度清零；</li>
 *   <li>{@code finalStatus} 是数据库生成列（{@code STORED}），
 *       这里标 {@code insertStrategy/updateStrategy = NEVER}，只读不写；
 *       逾期、临期、数据质量判定都在 SQL 里读它，避免各处口径分叉；</li>
 *   <li>截止时间双列：{@code dueDate}（纯日期）与 {@code dueTime}（精确时刻），
 *       由 {@code duePrecision} 决定用哪个，**不做日期补零到 00:00**。</li>
 * </ol>
 */
@TableName("foray_task")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayTaskDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 事项名称。
     */
    private String name;

    /**
     * 主项目编号。**只用于展示**：项目完成率必须按 {@code foray_task_extra_project} 的
     * 全部关联判定，否则「1/2 完成」会被算成「1/1」（审计 P2-7）。
     */
    private Long projectId;

    /**
     * 主责组部门编号。多选时首位为主责组，其余进 {@code foray_task_collab}。
     */
    private Long ownerDeptId;

    /**
     * 优先级：P0 / P1 / P2 / P3，默认 P2。
     */
    private String priority;

    /**
     * 执行状态：0 未开始 / 1 进行中 / 2 受阻 / 3 已完成 / 4 已取消。
     */
    private Integer execStatus;

    /**
     * 验收结果：null 未提交 / 1 通过 / 2 退回 / 3 取消。**只有 1 算完成**。
     */
    private Integer acceptResult;

    /**
     * 开始时间。
     */
    private LocalDateTime startTime;

    /**
     * 截止时刻（精确时刻精度时使用）。
     */
    private LocalDateTime dueTime;

    /**
     * 截止日期（纯日期精度时使用）。
     */
    private LocalDate dueDate;

    /**
     * 截止精度：1 纯日期 / 2 精确时刻，默认 2。
     */
    private Integer duePrecision;

    /**
     * 提交验收时间。
     */
    private LocalDateTime submitTime;

    /**
     * 验收通过时间，不得早于 {@link #submitTime}。
     */
    private LocalDateTime doneTime;

    private String description;

    /**
     * 阻塞说明，仅在 {@code execStatus = 2} 时有意义。
     */
    private String blockerNote;

    /**
     * 终态（数据库生成列，只读）。
     *
     * <p>{@code accept_result = 1 → 3；= 3 → 4；否则取 exec_status}。
     * 标 {@code NEVER} 是为了让 MyBatis-Plus 既不 INSERT 也不 UPDATE 这一列——
     * 生成列被写入会直接报 {@code The value specified for generated column ... is not allowed}。
     */
    @TableField(value = "final_status", insertStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER,
            updateStrategy = com.baomidou.mybatisplus.annotation.FieldStrategy.NEVER)
    private Integer finalStatus;

    /**
     * 来源：旧飞书记录编号；NULL 表示新系统内新建。
     *
     * <p>与 foray_legacy_id_map 的分工：那张表回答「这条旧记录迁成了谁」，这一列回答
     * 「这一行是不是迁来的」。旧门户只读窗口做差异回查时两者都要用。
     *
     * <p>这一列由迁移器写入，且只在插入时写、更新时不动——见各 MigrationHandler 的注释。
     */
    private String legacyId;

}