import {computed, ref} from 'vue';
import {SkillAPI} from '../../../services/skill';
import {useSkillList} from '../../../composables/useSkillList';
import {isOk} from '../../../utils/api';
import type {SkillDetailVO} from '../../../types/chat';

/**
 * 设置页「技能」页签的状态：清单、搜索词、选中项与详情。
 *
 * <p>清单复用 {@link useSkillList}：输入区「+」菜单与这里读的是同一条 `/skill/list`，
 * 不另写一份加载逻辑。详情是另一条请求 —— 清单不含正文，点开哪个才读哪个。</p>
 *
 * <p>两条加载各带请求序号：连续点选或连点刷新时，慢的旧响应不能覆盖后一次结果。</p>
 */
export function useSkillsTab() {
  const {skills, isLoading, loadError, load: loadList} = useSkillList();

  const searchQuery = ref('');
  const selectedName = ref<string | null>(null);
  const detail = ref<SkillDetailVO | null>(null);
  const detailLoading = ref(false);
  const detailError = ref('');
  let detailSeq = 0;

  const searchKeyword = computed(() => searchQuery.value.trim().toLowerCase());

  const visibleSkills = computed(() => {
    const keyword = searchKeyword.value;
    if (!keyword) return skills.value;
    return skills.value.filter(skill =>
      skill.name.toLowerCase().includes(keyword)
      || (skill.description ?? '').toLowerCase().includes(keyword));
  });

  const loadDetail = async (name: string): Promise<void> => {
    const seq = ++detailSeq;
    detailLoading.value = true;
    detailError.value = '';
    try {
      const res = await SkillAPI.detail(name);
      if (seq !== detailSeq) return;
      if (isOk(res.code) && res.data) {
        detail.value = res.data;
      } else {
        detail.value = null;
        detailError.value = res.errMsg || '';
      }
    } catch (err) {
      if (seq !== detailSeq) return;
      detail.value = null;
      detailError.value = err instanceof Error ? err.message : String(err);
    } finally {
      if (seq === detailSeq) detailLoading.value = false;
    }
  };

  /** 点选技能；同一项重复点击不重复请求，避免无谓地重读 SKILL.md。 */
  const selectSkill = (name: string): void => {
    if (selectedName.value === name) return;
    selectedName.value = name;
    detail.value = null;
    detailError.value = '';
    void loadDetail(name);
  };

  /** 返回技能列表：递增请求序号，防止在途的详情请求返回后回写已关闭的详情态。 */
  const clearSelection = (): void => {
    ++detailSeq;
    selectedName.value = null;
    detail.value = null;
    detailError.value = '';
    detailLoading.value = false;
  };

  /** 刷新清单：目录里增删 SKILL.md 后无需重开设置页；选中项已不存在就清掉详情。 */
  const refresh = async (): Promise<void> => {
    await loadList();
    const name = selectedName.value;
    if (!name) return;
    if (skills.value.some(skill => skill.name === name)) {
      await loadDetail(name);
      return;
    }
    clearSelection();
  };

  const retryDetail = (): void => {
    if (selectedName.value) void loadDetail(selectedName.value);
  };

  return {
    skills,
    isLoading,
    loadError,
    searchQuery,
    searchKeyword,
    visibleSkills,
    selectedName,
    detail,
    detailLoading,
    detailError,
    refresh,
    selectSkill,
    clearSelection,
    retryDetail,
  };
}
