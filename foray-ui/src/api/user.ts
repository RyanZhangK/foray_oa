/**
 * 系统用户（yudao /system/user）
 *
 * 只放页面渲染需要的只读查询：目前是「简单列表」——用来把考勤里值日的 userId 翻成昵称，
 * 不再依赖 src/mock 里编造的 memberName。
 */
import { get } from './request'

/** GET /system/user/simple-list 的一行（SystemUserSimpleRespVO 的超集，只声明用到的字段） */
export interface UserSimpleVO {
  id: number
  nickname: string
  /** 为空表示未分配部门 */
  deptId?: number | null
  deptName?: string | null
}

/** 全部可分配用户（未删、未停用），不传 deptId = 全员 */
export function getUserSimpleListApi(deptId?: number) {
  return get<UserSimpleVO[]>('/system/user/simple-list', deptId ? { deptId } : undefined)
}