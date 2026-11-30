package cn.foray.oa.server.dal.dataobject.migration;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * 迁移批次 DO（表 {@code foray_migration_batch}）。
 *
 * <p>一张旧表迁一次 = 一条批次行。它承载两件事：
 * <ol>
 *   <li><b>行数守恒</b>：{@code successCount + droppedCount == sourceCount}，不平就是校验失败；</li>
 *   <li><b>幂等的可观察证据</b>：第二次跑同一份导出时，{@code insertedCount} 必须为 0，
 *       {@code updatedCount} 等于源行数。</li>
 * </ol>
 *
 * <p>{@code status}：1 进行中 / 2 成功 / 3 失败。失败时整表事务回滚，
 * 业务表不留半张表，但批次行与 issue 保留下来供排查（issue 在独立事务里写）。
 */
@TableName("foray_migration_batch")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayMigrationBatchDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 迁移批次号。
     */
    private String batchNo;

    /**
     * 旧表语义键。
     */
    private String legacyTable;

    /**
     * 新表名。
     */
    private String targetTable;

    /**
     * 旧导出里的记录数。
     */
    private Integer sourceCount;

    /**
     * 成功映射的记录数。
     */
    private Integer successCount;

    /**
     * 人工确认不迁移的记录数。
     */
    private Integer droppedCount;

    /**
     * 本次新插入的业务行数；第二次跑必须为 0。
     */
    private Integer insertedCount;

    /**
     * 本次走 update 分支的行数。
     */
    private Integer updatedCount;

    /**
     * 迁移前目标表行数（空跑也量）。
     *
     * <p>存下来的意义：报告要回答「这一轮到底往目标表加了几行」，
     * 而 {@code insertedCount} 只统计本次新插入的映射行，
     * 二次跑时两者都为 0，靠前后行数才能证明「没有重复插入」。
     */
    private Long beforeRows;

    /**
     * 迁移后目标表行数（空跑也量）。
     */
    private Long afterRows;

    /**
     * 本次登记的 issue 数。
     */
    private Integer issueCount;

    /**
     * 状态：1 进行中 / 2 成功 / 3 失败。
     */
    private Integer status;

    /**
     * 失败原因或校验摘要。
     */
    private String detail;

    /**
     * 开始时间。
     */
    private LocalDateTime startedAt;

    /**
     * 结束时间。
     */
    private LocalDateTime finishedAt;

}