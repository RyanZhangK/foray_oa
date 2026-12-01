import { onBeforeUnmount, onMounted, ref, type Ref } from "vue";

/** 手机断点：与 02-visual.md 的「<900px 视为手机」一致。 */
const QUERY = "(max-width: 899px)";

/**
 * 页面是否需要按手机版式渲染。
 *
 * <p>只用一处 matchMedia，弹窗走 fullscreen、宽表换卡片式列表都读这一个值，
 * 避免每个弹窗各写一份 window.innerWidth 判断。
 */
export function useMobile(): { mobile: Ref<boolean> } {
  const mobile = ref(false);
  let mql: MediaQueryList | null = null;
  const sync = (event?: MediaQueryListEvent): void => {
    mobile.value = event ? event.matches : Boolean(mql?.matches);
  };

  onMounted(() => {
    if (typeof window === "undefined" || typeof window.matchMedia !== "function") {
      return;
    }
    mql = window.matchMedia(QUERY);
    sync();
    mql.addEventListener("change", sync);
  });

  onBeforeUnmount(() => {
    mql?.removeEventListener("change", sync);
    mql = null;
  });

  return { mobile };
}