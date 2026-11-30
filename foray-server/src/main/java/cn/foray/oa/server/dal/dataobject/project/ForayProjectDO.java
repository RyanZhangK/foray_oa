package cn.foray.oa.server.dal.dataobject.project;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;

/**
 * Foray 项目 DO（表 {@code foray_project}）。
 *
 * <p>字段与 {@code docs/stage0-field-mapping.md} 2.1 节逐项对应。
 * 注意本表**不带 tenant_id**（{@link BaseDO} 本来就没有），与 plan.md 的
 * 「业务表跨租户共享、租户隔离在 yudao 侧」一致。
 *
 * <p>时间精度：{@code plan_start} / {@code plan_end} 是纯日期 {@link LocalDate}，
 * 不补时刻——plan.md 1.2 / 2 / 6.1 的硬约束。
 */
@TableName("foray_project")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayProjectDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 项目名称。旧门户空名迁移为「(未命名)」并进确认清单。
     */
    private String name;

    /**
     * 项目说明。
     */
    private String description;

    /**
     * 主责组部门编号，对应 {@code system_dept.id}。
     */
    private Long ownerDeptId;

    /**
     * 计划开始日期（纯日期）。
     */
    private LocalDate planStart;

    /**
     * 计划结束日期（纯日期）。
     */
    private LocalDate planEnd;

    /**
     * 项目状态：筹备中 / 进行中 / 已结束 / 已归档。
     *
     * <p>存中文原值，与旧门户 {@code PROJECT_STATUSES} 逐字一致，便于迁移比对。
     */
    private String status;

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