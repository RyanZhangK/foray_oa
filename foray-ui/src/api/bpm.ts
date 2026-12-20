/**
 * BPM 工作流只读接口（yudao-module-bpm，/bpm/**）
 *
 * 采购详情抽屉的「审批轨迹」直接读流程引擎的真实数据，不再用前端编造的轨迹：
 *   - GET /bpm/process-instance/get?id=<pi>                         流程实例（补「发起」节点）
 *   - GET /bpm/task/list-by-process-instance-id?processInstanceId=  该实例下所有审批任务
 *   - GET /bpm/task/todo-page                                       当前登录用户的待办分页
 *
 * 时间字段说明：yudao 这几个 VO 的 LocalDateTime **没有加 @JsonFormat**，Jackson 把
 * LocalDateTime 序列化成 **毫秒数字**（如 1796306142000），不是 "yyyy-MM-dd HH:mm:ss" 字符串。
 * 所以这里的 startTime / endTime / createTime 一律声明为 `number`，
 * 展示与比较前必须过 @/utils/epoch 的 toEpochMs / formatEpochDateTime（兼容两种形态）。
 */
import { get } from './request'
import type { PageResult } from './schedule'

/** 任务状态（BpmTaskStatusEnum）：-2 跳过 / -1 未开始 / 0 待审批 / 1 审批中 / 2 审批通过 / 3 审批不通过 / 4 已取消 / 5 已退回 / 7 审批通过中 */
export type BpmTaskStatus = -2 | -1 | 0 | 1 | 2 | 3 | 4 | 5 | 7

/**
 * 流程实例状态（BpmProcessInstanceStatusEnum）：
 * -1 未开始 / 1 审批中 / 2 审批通过 / 3 审批不通过 / 4 已取消
 */
export type BpmProcessInstanceStatus = -1 | 1 | 2 | 3 | 4

export const BPM_TASK_STATUS_NAME: Record<BpmTaskStatus, string> = {
  [-2]: '已跳过',
  [-1]: '未开始',
  0: '待审批',
  1: '审批中',
  2: '审批通过',
  3: '审批不通过',
  4: '已取消',
  5: '已退回',
  7: '审批通过中',
}

export const BPM_PROCESS_STATUS_LABEL: Record<BpmProcessInstanceStatus, string> = {
  [-1]: '未开始',
  1: '审批中',
  2: '审批通过',
  3: '审批不通过',
  4: '已取消',
}

/** 任务上的人员（assigneeUser / ownerUser / startUser 同一形状，只声明用到的字段） */
export interface BpmUserVO {
  id: number
  nickname: string
  deptId?: number | null
  deptName?: string | null
}

/** GET /bpm/task/list-by-process-instance-id 的一行（TaskRespVO） */
export interface BpmTaskVO {
  id: string
  /** 节点名，例如「部门负责人审批」 */
  name: string
  /** 毫秒数字（yudao 未加 @JsonFormat） */
  createTime?: number
  /** 毫秒数字；进行中为 null */
  endTime?: number | null
  durationInMillis?: number | null
  status: BpmTaskStatus
  /** 审批意见（通过 / 驳回时填） */
  reason?: string | null
  assigneeUser?: BpmUserVO | null
  ownerUser?: BpmUserVO | null
  taskDefinitionKey?: string
  processInstanceId: string
}

/** GET /bpm/process-instance/get 的返回（ProcessInstanceRespVO 的子集） */
export interface BpmProcessInstanceVO {
  id: string
  /** 流程名，例如「采购申请审批」 */
  name?: string
  /** BpmProcessInstanceStatusEnum */
  status: BpmProcessInstanceStatus
  /** 毫秒数字 */
  startTime?: number
  /** 毫秒数字 */
  endTime?: number | null
  startUser?: BpmUserVO | null
  processDefinition?: { key?: string; name?: string } | null
  businessKey?: string | null
}

/** 待办分页的一行（TaskTodoRespVO）：与 list-by-process-instance-id 同形状，外加任务名等 */
export interface BpmTodoTaskVO extends BpmTaskVO {
  /** 任务标题（通常带业务摘要） */
  taskDefinitionName?: string
}

export interface BpmTodoPageParams {
  pageNo: number
  pageSize: number
  /** 只统计某一流程的待办（如 `foray_procurement`）；不传 = 当前登录用户全部待办 */
  processDefinitionKey?: string
}

export function getProcessInstanceApi(id: string) {
  return get<BpmProcessInstanceVO>('/bpm/process-instance/get', { id })
}

export function getTaskListByProcessInstanceApi(processInstanceId: string) {
  return get<BpmTaskVO[]>('/bpm/task/list-by-process-instance-id', { processInstanceId })
}

/** 当前登录用户的待办（total 即「待我审批」的真实条数） */
export function getTodoTaskPageApi(params: BpmTodoPageParams) {
  return get<PageResult<BpmTodoTaskVO>>('/bpm/task/todo-page', { ...params })
}