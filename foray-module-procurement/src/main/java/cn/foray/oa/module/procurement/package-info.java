/**
 * Foray 自建模块：物资采购（plan.md 3.3）。
 *
 * <p>模块边界（硬约束，见 docs/stage1-skeleton.md）：
 * 本模块只允许向下依赖 yudao 的 api 包（system / infra / bpm），
 * 不得依赖 foray-module-core、foray-module-attendance 与 foray-server。
 * 附件走 yudao-module-infra 的文件服务，组长批复走 yudao-module-bpm，
 * 不自建审批与存储。
 */
package cn.foray.oa.module.procurement;