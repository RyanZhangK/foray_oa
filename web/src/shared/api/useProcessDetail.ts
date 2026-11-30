import { onMounted, ref } from "vue";
import { clearRequestedId, fetchProcessTarget, forayGet, requestedId } from "./foray";

/**
 * 「从待办点进来直接打开那一条」的公共逻辑。
 *
 * 三种入口都要认：
 * - `?id=32`：别处直接带业务编号过来；
 * - `?processInstanceId=...`：从 BPM 待办点进来。yudao 的待办 VO 不带 businessKey，
 *   得先向后端换一次业务编号；
 * - 都没有：普通列表页，什么也不做。
 *
 * 两条共同的判断放在这里，避免两个页面各写一份：
 * 1. **定位失败静默回落**——用户点的是「验收/批复」，跳转失败不该比业务动作更显眼；
 * 2. **关闭时清掉 ?id=**——不清掉的话关掉详情一刷新又弹出来。
 *
 * @param bizType 这个页面负责的业务类型（task / procurement）
 * @param pathOf  业务编号 → 详情接口路径
 */
export function useProcessDetail<T>(bizType: string, pathOf: (id: string) => string) {
  const detail = ref<T | null>(null);
  const detailError = ref("");

  async function openDetail(id: string): Promise<void> {
    try {
      detail.value = await forayGet<T>(pathOf(id));
      detailError.value = "";
    } catch (problem) {
      detail.value = null;
      detailError.value = problem instanceof Error ? problem.message : String(problem);
    }
  }

  function closeDetail(): void {
    detail.value = null;
    detailError.value = "";
    clearRequestedId();
  }

  onMounted(async () => {
    const byId = requestedId();
    if (byId !== null) {
      await openDetail(String(byId));
      return;
    }
    const processInstanceId = new URLSearchParams(window.location.search).get("processInstanceId");
    if (!processInstanceId) return;
    try {
      const target = await fetchProcessTarget(processInstanceId);
      if (target.bizType === bizType && target.businessId !== null) {
        await openDetail(String(target.businessId));
      }
    } catch {
      // 定位失败就留在列表页：待办本身还能正常办理
    }
  });

  return { detail, detailError, openDetail, closeDetail };
}
