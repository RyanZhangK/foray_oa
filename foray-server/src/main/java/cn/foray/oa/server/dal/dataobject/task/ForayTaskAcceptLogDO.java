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
 * <p>验收结论由 Flowable 流程（{@code foray_task_accept}）结束后回写
 * {@code foray_task.accept_result}，本表留痕并记录流程实例编号，
 * 这样「这条验收是谁批的、走的哪次流程」都能对上，而不是只剩一个结论值。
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

    /**
     * Flowable 流程实例编号。
     *
     * <p>可空：早期直接写列的验收记录没有流程实例。
     */
    private String processInstanceId;

}
