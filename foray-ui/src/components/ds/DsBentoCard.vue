<script setup lang="ts">
/**
 * DsBentoCard —— Bento 格（首页及后续所有“格状”分区的唯一卡片）
 *
 * 设计约束（design-brief.md §6 / R4 / R5 / R9 / §12）：
 *   - 卡片永远是**不透明** --color-surface (#2c2c2e)，毛玻璃只用于侧栏与浮层；
 *   - 唯一一档大圆角 12px，无黑色投影，只用 1px 8% 描边与“窗口光”上缘划线；
 *   - 跨列：`span` 是**当前栅格**下的跨度（1–4），页面按自己的列数算好再传（首页见 cellSpan）；
 *     `rowSpan` 是 44px 的整数倍，只在 4 列时传；两者都写内联样式，不依赖媒体查询；
 *   - 行跨度走内联 grid-row：CSS 变量 + 媒体查询在一段"看不见的响应式"里很容易失效，实测踩过；
 *   - <768px：栅格只剩一列，卡片强制 span 1 + 行高按内容（否则 5 行跨度会把下一张卡压上去）；
 *   - 拖拽只从手柄开始：手柄槽默认藏在标题左侧，hover / :focus-within 时淡入；
 *     拖拽中整格只让底色上移一档（--color-surface-raised），不做位移/缩放动画。
 *
 * 插槽：
 *   default  内容
 *   head     典型头部（标题 + 说明 + meta）：给了就整段替换默认头部
 *   title    只要标题（默认渲染 serif 17px）
 *   meta     标题右侧的小字（单位、时间范围、计数）
 *   actions  右上角操作（链接 / 按钮 / 隐藏菜单）
 *   handle   拖拽手柄（传 draggable 时显示槽位）
 *   footer   底部区域（与内容用一线分隔）
 */
import { computed } from 'vue'

const props = withDefaults(
  defineProps<{
    /** 标题文案（给了 title 插槽时忽略） */
    title?: string
    /** 一句话说明（12px 次要色，行数上限 2 行） */
    description?: string
    /** 4 列栅格下的跨度：1–4（'full' = 4） */
    span?: number | 'full'
    /** 占据的行数 × 44px；不传则自适应内容（移动端失效） */
    rowSpan?: number
    /** 是否显示拖拽手柄槽（拖拽行为由父级负责，卡片只管样式） */
    draggable?: boolean
    /** 拖拽进行中：只改底色 */
    dragging?: boolean
    /** 作为放置目标高亮：同样只改底色 + 虚线 outline */
    dropTarget?: boolean
    /** 内边距档：md=20px（默认），sm=16px（表格类内容） */
    padding?: 'md' | 'sm'
    /** 内容区是否自带滚动（固定行高时用） */
    scrollBody?: boolean
    /** 屏幕阅读器里这格的位置，例如「第 2 个，共 6 个」；同时作为 data-position 供调试/审计定位 */
    positionLabel?: string
    /** data-* 钩子：卡片的稳定标识（dragstart 写、dragover 读，delegate 到栅格容器时用） */
    cardKey?: string
  }>(),
  {
    title: '',
    description: '',
    span: 1,
    rowSpan: undefined,
    draggable: false,
    dragging: false,
    dropTarget: false,
    padding: 'md',
    scrollBody: false,
    positionLabel: '',
    cardKey: '',
  },
)

const spanValue = computed(() =>
  props.span === 'full' ? 4 : Math.round(Math.min(Math.max(props.span, 1), 4)),
)

/** 列跨度：内联写（不靠媒体查询收敛 —— 这个组合里 scoped 媒体查询实测不生效，别赌它） */
const gridColumnStyle = computed(() => ({ gridColumn: `span ${spanValue.value}` }))

/**
 * 行跨度同样内联 grid-row：2 列 / 1 列时卡片必须回内容高度（页面此时不传 rowSpan），
 * 否则 5 行跨度（268px）会把下一张卡顶起来。
 */
const gridRowStyle = computed(() => ({ gridRow: props.rowSpan ? `span ${props.rowSpan}` : undefined }))
</script>

<template>
  <section
    class="bento"
    :class="[
      `bento--pad-${padding}`,
      { 'is-dragging': dragging, 'is-drop-target': dropTarget, 'is-draggable': draggable },
    ]"
    :style="[gridColumnStyle, gridRowStyle]"
    :data-position="positionLabel || undefined"
    :data-card="cardKey || undefined"
  >
    <header class="bento__head">
      <span v-if="draggable" class="bento__handle-slot">
        <slot name="handle" />
      </span>
      <slot name="head">
        <div class="bento__heading">
          <slot name="title">
            <h2 v-if="title" class="bento__title">{{ title }}</h2>
          </slot>
          <p v-if="description" class="bento__desc">{{ description }}</p>
          <span v-if="$slots.meta" class="bento__meta"><slot name="meta" /></span>
        </div>
      </slot>
      <div v-if="$slots.actions" class="bento__actions">
        <slot name="actions" />
      </div>
    </header>

    <div class="bento__body" :class="{ 'bento__body--scroll': scrollBody }">
      <slot />
    </div>

    <footer v-if="$slots.footer" class="bento__foot">
      <slot name="footer" />
    </footer>
  </section>
</template>

<style scoped lang="scss">
.bento {
  display: flex;
  flex-direction: column;
  min-width: 0;
  container-type: inline-size;
  /* 高度按 44px 节拍走；内容固定行高时超出部分裁掉（页面按预算排版，不会真裁）
     align-self 交给页面：4 列时等高（stretch），2 列时按内容（start） */
  overflow: hidden;
  border-radius: var(--radius-lg);
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  box-shadow: var(--elevation-flat);
  transition:
    background-color var(--duration-base) var(--ease-out),
    border-color var(--duration-base) var(--ease-out),
    outline-color var(--duration-base) var(--ease-out);
}

.bento--pad-md {
  padding: var(--space-5);
}

.bento--pad-sm {
  padding: var(--space-4);
}

/* 手机上一律收到 16px：卡宽只有 ~320px，20px 内边距会把两行文字挤成四行 */
@media (max-width: 767px) {
  .bento--pad-md,
  .bento--pad-sm {
    padding: var(--space-4);
  }
}

/* 拖拽中 / 放置目标：只换底色（+ 可见 outline），不位移不缩放（R9 / §12） */
.bento.is-dragging {
  background: var(--color-surface-raised);
}

.bento.is-drop-target {
  background: var(--color-surface-raised);
  outline: 1px dashed var(--color-line-strong);
  outline-offset: -1px;
}

/* ---------- 头 ---------- */
.bento__head {
  display: flex;
  align-items: flex-start;
  gap: var(--space-2);
  margin-bottom: var(--space-4);
  min-height: 22px;
}

.bento__handle-slot {
  display: inline-flex;
  align-items: center;
  margin-left: calc(var(--space-2) * -1);
  opacity: 0;
  transition: opacity var(--duration-fast) var(--ease-out);
}

.bento.is-draggable:hover .bento__handle-slot,
.bento.is-draggable:focus-within .bento__handle-slot,
.bento.is-dragging .bento__handle-slot {
  opacity: 1;
}

.bento__heading {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}

.bento__title {
  margin: 0;
  font-family: var(--font-serif);
  font-size: var(--font-size-17);
  font-weight: var(--font-weight-semi);
  /* 1.2 的行盒（20.4px）压不住宋体的实际墨迹高度（实测 25px），
     字会向上溢出 2.6px 顶进卡片的 padding；1.5 让行盒容得下字形 */
  line-height: 1.5;
  letter-spacing: var(--letter-spacing-tight);
  color: var(--color-fg);
}

.bento__desc {
  margin: 0;
  font-size: var(--font-size-12);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.bento__meta {
  font-size: var(--font-size-11);
  line-height: var(--line-height-ui);
  color: var(--color-fg-secondary);
}

.bento__actions {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  flex: none;
  margin-top: -2px;
}

/* ---------- 体 ---------- */
.bento__body {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.bento__body--scroll {
  overflow-y: auto;
  margin-right: calc(var(--space-2) * -1);
  padding-right: var(--space-2);
}

.bento__foot {
  margin-top: var(--space-3);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-line);
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-2);
  font-size: var(--font-size-12);
  color: var(--color-fg-secondary);
}

/* ---------- 断点：4 列 → 2 列 → 1 列（合同 §12） ----------
   列跨度直接写内联 grid-column（见 gridColumnStyle）：这个版本里写在 @media 里的
   scoped 选择器实测不生效（构建产物里语句是完整的，浏览器却不应用），不赌它。
   跨列收敛与行跨度都交给页面按 gridColumns 计算后传进来。 */
</style>
