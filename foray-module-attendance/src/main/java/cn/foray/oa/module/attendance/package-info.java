/**
 * Foray 自建模块：考勤、值日（plan.md 3.3）。
 *
 * <p>模块边界（硬约束，见 docs/stage1-skeleton.md）：
 * 本模块只允许向下依赖 yudao 的 api 包（system / infra / bpm），
 * 不得依赖 foray-module-core、foray-module-procurement 与 foray-server。
 * 人员与部门一律走 yudao-module-system-api，不绕开它直连 system 的 dal。
 *
 * <p>口径备忘：周结算阈值为 {@code > 30} 小时（恰好 30 小时不算达标），
 * 一周取北京时间周一 00:00 至周日 24:00，口径来源见 docs/stage0-field-mapping.md 2.5.3。
 */
package cn.foray.oa.module.attendance;