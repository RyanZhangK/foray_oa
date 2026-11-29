package cn.foray.oa.server.dal.dataobject.task;

import cn.iocoder.yudao.framework.mybatis.core.dataobject.BaseDO;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

/**
 * Foray 事项验收日志 DO（表 {@code foray_task_accept_log}）。
 *
 * <p>阶段 2 不接 Flowable，验收结论直接写 {@code foray_task.accept_result}，
 * 本表留痕。等到接 BPM 时仍是同一张表，历史数据不用改口径。
 */
@TableName("foray_task_accept_log")
@Data
@EqualsAndHashCode(callSuper = true)
public class ForayTaskAcceptLogDO extends BaseDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    /**
     * 结论：1 通过 / 2 退回 / 3 取消。
     */
    private Integer result;

    /**
     * 验收意见。
     */
    private String comment;

    /**
     * 操作人用户编号。
     */
    private Long operatorId;

    private LocalDateTime operateTime;

}
