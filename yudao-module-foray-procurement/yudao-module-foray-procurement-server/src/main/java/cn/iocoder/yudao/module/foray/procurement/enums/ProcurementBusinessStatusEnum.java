package cn.iocoder.yudao.module.foray.procurement.enums;

import cn.iocoder.yudao.framework.common.core.ArrayValuable;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;
import java.util.Objects;

/**
 * 采购申请的业务状态。
 *
 * <p>设计要点（BPM 双状态源一致性）：
 * <ol>
 *   <li><b>业务状态是唯一事实来源</b>。BPM 流程实例状态（RUNNING / APPROVE / REJECT / CANCEL）只通过
 *       {@link cn.iocoder.yudao.module.foray.procurement.framework.bpm.core.ProcurementProcessStatusListener}
 *       映射成这里的业务状态，前端永远不能直接写本字段；</li>
 *   <li>状态只能「向前」推进，回调时带有 {status ∈ 允许集合} 的条件更新，重复投递（重放）自然幂等；</li>
 *   <li>DRAFT 是本模块自己的草稿态，BPM 里没有对应流程实例；SUBMITTED 是「已发起、等待第一个任务」的过渡态，
 *       BPM 侧可在极短时间内从 NOT_START 跳到 RUNNING。</li>
 * </ol>
 *
 * @author foray
 */
@Getter
@AllArgsConstructor
public enum ProcurementBusinessStatusEnum implements ArrayValuable<Integer> {

    DRAFT(0, "草稿"),
    SUBMITTED(1, "已提交"),
    APPROVING(2, "审批中"),
    APPROVED(3, "已审批"),
    REJECTED(4, "已驳回"),
    CANCELLED(5, "已取消"),
    PURCHASED(6, "已采购"),
    CLOSED(7, "已关闭");

    public static final Integer[] ARRAYS = Arrays.stream(values()).map(ProcurementBusinessStatusEnum::getStatus)
            .toArray(Integer[]::new);

    /**
     * 状态
     */
    private final Integer status;
    /**
     * 描述
     */
    private final String desc;

    @Override
    public Integer[] array() {
        return ARRAYS;
    }

    public static ProcurementBusinessStatusEnum valueOf(Integer status) {
        return Arrays.stream(values()).filter(item -> Objects.equals(item.status, status)).findFirst().orElse(null);
    }

    /**
     * 是否允许编辑（修改 / 删除明细、发票）
     */
    public static boolean isEditable(Integer status) {
        return Objects.equals(status, DRAFT.getStatus()) || Objects.equals(status, REJECTED.getStatus());
    }

    /**
     * 是否已进入审批（含审批中 / 已通过 / 已驳回 / 已完成 / 已取消），用于「草稿才可删」的判定
     */
    public static boolean isSubmitted(Integer status) {
        return status != null && !Objects.equals(status, DRAFT.getStatus())
                && !Objects.equals(status, REJECTED.getStatus());
    }

    /**
     * 是否处于流程进行中（可以取消流程）
     */
    public static boolean isInProcess(Integer status) {
        return Objects.equals(status, SUBMITTED.getStatus()) || Objects.equals(status, APPROVING.getStatus());
    }

}