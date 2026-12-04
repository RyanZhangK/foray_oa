/**
 * 系统部门（yudao /system/dept）
 *
 * 只放页面渲染需要的只读查询：目前是「精简列表」——考勤阈值档位页挂靠部门时用来选部门。
 * GET /system/dept/simple-list 在后端没有 @PreAuthorize，登录后即可调用（只返回已开启的部门）；
 * 同时保留 /list-all-simple 这个 yudao 原始别名，两者同源（DeptController 同时映射）。
 */
import { get } from './request'

/** GET /system/dept/simple-list 的一行（DeptSimpleRespVO，只有这三个字段） */
export interface DeptSimpleVO {
  id: number
  name: string
  /** 根部门（比如「芋道源码」那一层）的 parentId 是 0 */
  parentId: number
}

/** 全部已开启的部门，平铺返回，父子关系靠 parentId 自己拼树 */
export function getDeptSimpleListApi() {
  return get<DeptSimpleVO[]>('/system/dept/simple-list')
}