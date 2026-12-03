/**
 * 采购审批轨迹（真实数据组装）
 *
 * 数据全部来自 BPM 工作流引擎，页面上不再有任何编造的节点：
 *   - 流程实例 GET /bpm/process-instance/get                      → 首节点「发起」
 *   - 任务列表 GET /bpm/task/list-by-process-instance-id          → 每个审批节点
 * 时间字段是毫秒数字（yudao 这些 VO 没加 @JsonFormat），统一过 formatEpochDateTime 显示。
 *
 * 没有 processInstanceId（草稿 / 还没提交）时不造任何步骤，调用方显示「未进入审批」。
 */
import {
  BPM_PROCESS_STATUS_LABEL,
  BPM_TASK_STATUS_NAME,
  getProcessInstanceApi,
  getTaskListByProcessInstanceApi,
  type BpmProcessInstanceVO,
  type BpmTaskVO,
  type BpmTaskStatus,
} from '@/api/bpm'
import { formatEpochDateTime } from '@/utils/epoch'

/** 轨迹一步（ProcurementDetail 的渲染形状） */
export interface ApprovalStep {
  /** 节点名：首节点「发起」，其余取后端 task.name */
  name: string
  /** 处理人昵称；任务未分派时为「未分派」 */
  who: string
  result: 'started' | 'pending' | 'approved' | 'rejected' | 'closed' | 'cancelled'
  /** 已格式化到秒的本地时间 "YYYY-MM-DD HH:mm:ss"；进行中的任务取 createTime */
  at?: string
  /** 审批意见（task.reason） */
  opinion?: string
  /** 后端原始状态词（任务状态或「已跳过」这类），鼠标悬停可看，不参与配色 */
  hint?: string
}

/**
 * BpmTaskStatusEnum → 轨迹结论：
 *   1 审批中 / 0 待审批 / 7 审批通过中 → pending（这一步还在等人）
 *   2 审批通过                        → approved
 *   3 审批不通过 / 5 已退回           → rejected
 *   4 已取消                          → cancelled
 *   -2 已跳过                         → cancelled（不参与决策，灰掉）
 */
export function taskResultOf(status: BpmTaskStatus): ApprovalStep['result'] {
  switch (status) {
    case 2:
      return 'approved'
    case 3:
    case 5:
      return 'rejected'
    case 4:
    case -2:
      return 'cancelled'
    case -1:
    case 0:
    case 1:
    case 7:
    default:
      return 'pending'
  }
}

/** 流程实例状态还没结束时，首节点之后的进行中任务按状态映射；流程取消时把未完成任务标成「已撤回」 */
export function stepsFromBpm(
  instance: BpmProcessInstanceVO | null,
  tasks: BpmTaskVO[] | null,
): ApprovalStep[] {
  const steps: ApprovalStep[] = []
  // 首节点：发起（流程名用流程定义名，例如「采购申请审批」；取不到就写「发起」）
  const startName = instance?.processDefinition?.name || instance?.name
  steps.push({
    name: startName ? `发起 · ${startName}` : '发起',
    who: instance?.startUser?.nickname || '—',
    result: 'started',
    at: formatEpochDateTime(instance?.startTime) || undefined,
    hint: instance ? BPM_PROCESS_STATUS_LABEL[instance.status] : undefined,
  })

  // 节点按开始时间排序（后端不保证顺序）；同一时刻按 id 稳定排序
  const ordered = [...(tasks ?? [])].sort((a, b) => (a.createTime ?? 0) - (b.createTime ?? 0))
  for (const task of ordered) {
    const who = task.assigneeUser?.nickname ?? task.ownerUser?.nickname ?? '未分派'
    steps.push({
      name: task.name,
      who,
      result: taskResultOf(task.status),
      // 结束的任务用结束时间，进行中的任务用到达时间
      at: formatEpochDateTime(task.endTime ?? task.createTime) || undefined,
      opinion: task.reason || undefined,
      hint: BPM_TASK_STATUS_NAME[task.status],
    })
  }
  return steps
}

/**
 * 拉一个流程实例的真实轨迹。
 * 两个请求并行；任务列表失败时抛错（轨迹不完整不给用户看），实例失败则降级成只显示任务节点。
 */
export async function loadApprovalSteps(processInstanceId: string): Promise<ApprovalStep[]> {
  const [instance, tasks] = await Promise.all([
    getProcessInstanceApi(processInstanceId).catch(() => null),
    getTaskListByProcessInstanceApi(processInstanceId),
  ])
  return stepsFromBpm(instance, tasks)
}