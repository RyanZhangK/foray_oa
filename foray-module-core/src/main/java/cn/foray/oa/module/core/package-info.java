/**
 * Foray 自建模块：事项、项目、日程（plan.md 3.3）。
 *
 * <p>模块边界（硬约束，见 docs/stage1-skeleton.md）：
 * 本模块只允许向下依赖 yudao 的 api 包（system / infra / bpm），
 * 不得依赖 foray-module-attendance、foray-module-procurement 与 foray-server。
 * 跨模块协作只经 yudao api 包或 Spring 事件，不直接引用对方的 service / dal。
 */
package cn.foray.oa.module.core;