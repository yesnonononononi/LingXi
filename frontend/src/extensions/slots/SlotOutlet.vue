<script lang="ts">
import {
  computed,
  defineComponent,
  h,
  onErrorCaptured,
  ref,
  watch,
  type PropType,
  type VNodeChild,
} from 'vue';
import type {SlotKind} from './contract';
import {
  resolveChainMatch,
  resolveHocEntries,
  resolveKeyedEntry,
  resolveListEntries,
  resolveSingleEntry,
  type StoredSlotEntry,
} from './dispatch';
import {globalSlotRegistry, type SlotRegistry} from './registry';

/**
 * 单个外部条目的错误边界：捕获 setup/render 异常，避免插件崩溃拖垮整个宿主视图。
 * `abdicate=true` 时通知注册表退位，促使 `<SlotOutlet>` 回落内置默认或下一候选。
 */
const EntryBoundary = defineComponent({
  name: 'SlotEntryBoundary',
  props: {
    slotName: {type: String, required: true},
    entry: {type: Object as PropType<StoredSlotEntry>, required: true},
    registry: {type: Object as PropType<SlotRegistry>, required: true},
    abdicate: {type: Boolean, required: true},
    renderNode: {type: Function as PropType<() => VNodeChild>, required: true},
  },
  setup(props, {slots}) {
    const failed = ref(false);

    watch(
      () => props.entry,
      () => {
        failed.value = false;
      },
    );

    onErrorCaptured((err) => {
      failed.value = true;
      props.registry.reportEntryError(props.slotName, props.entry.key, err, props.abdicate);
      return false;
    });

    return () => {
      if (failed.value) {
        return slots.fallback ? slots.fallback() : null;
      }
      return props.renderNode();
    };
  },
});

export default defineComponent({
  name: 'SlotOutlet',
  props: {
    name: {type: String, required: true},
    kind: {type: String as PropType<SlotKind>, default: undefined},
    owner: {type: Object as PropType<object>, default: () => ({})},
    entryKey: {type: String, default: undefined},
    hoc: {type: String, default: undefined},
    registry: {type: Object as PropType<SlotRegistry>, default: () => globalSlotRegistry},
  },
  setup(props, {slots}) {
    const resolvedKind = computed<SlotKind>(() => {
      if (props.kind) return props.kind;
      return props.registry.readDeclaration(props.name)?.kind ?? 'single';
    });

    function wrapWithHoc(inner: () => VNodeChild): VNodeChild {
      if (!props.hoc) return inner();
      const hocEntries = resolveHocEntries(props.registry.listEntries(props.hoc), props.entryKey);
      let current = inner;
      for (let i = hocEntries.length - 1; i >= 0; i -= 1) {
        const hocEntry = hocEntries[i];
        const nextInner = current;
        current = () =>
          h(
            EntryBoundary,
            {
              key: `hoc:${hocEntry.key}`,
              slotName: props.hoc!,
              entry: hocEntry,
              registry: props.registry,
              abdicate: false,
              renderNode: () => h(hocEntry.component, props.owner as Record<string, unknown>, {default: nextInner}),
            },
            {fallback: nextInner},
          );
      }
      return current();
    }

    function renderInner(): VNodeChild {
      const entries = props.registry.listEntries(props.name);
      const kind = resolvedKind.value;
      const ownerProps = props.owner as Record<string, unknown>;
      const fallback = () => (slots.default ? slots.default(ownerProps) : null);

      if (kind === 'single') {
        const selectedKey = props.registry.readSingleSelection(props.name);
        const resolution = resolveSingleEntry(entries, selectedKey);
        if (resolution.status !== 'selected') {
          return fallback();
        }
        const entry = resolution.entry;
        return h(
          EntryBoundary,
          {
            key: `single:${entry.key}`,
            slotName: props.name,
            entry,
            registry: props.registry,
            abdicate: true,
            renderNode: () => h(entry.component, ownerProps, {default: fallback}),
          },
          {fallback},
        );
      }

      if (kind === 'list') {
        const list = resolveListEntries(entries);
        const nodes = list.map(entry =>
          h(EntryBoundary, {
            key: `list:${entry.key}`,
            slotName: props.name,
            entry,
            registry: props.registry,
            abdicate: true,
            renderNode: () => h(entry.component, ownerProps),
          }),
        );
        return slots.default ? [slots.default(ownerProps), ...nodes] : nodes;
      }

      if (kind === 'keyed') {
        if (!props.entryKey) return fallback();
        const entry = resolveKeyedEntry(entries, props.entryKey);
        if (!entry) return fallback();
        return h(
          EntryBoundary,
          {
            key: `keyed:${entry.key}`,
            slotName: props.name,
            entry,
            registry: props.registry,
            abdicate: true,
            renderNode: () => h(entry.component, ownerProps),
          },
          {fallback},
        );
      }

      if (kind === 'chain') {
        const matched = resolveChainMatch(entries, ownerProps, (entry, err) => {
          props.registry.reportEntryError(props.name, entry.key, err, true);
        });
        if (!matched) return fallback();
        return h(
          EntryBoundary,
          {
            key: `chain:${matched.entry.key}`,
            slotName: props.name,
            entry: matched.entry,
            registry: props.registry,
            abdicate: false,
            renderNode: () =>
              h(matched.entry.component, {
                ...ownerProps,
                matched: matched.matched,
              }),
          },
          {fallback},
        );
      }

      // kind === 'hoc' 直接作为根出口使用
      const hocEntries = resolveHocEntries(entries, props.entryKey);
      let current: () => VNodeChild = fallback;
      for (let i = hocEntries.length - 1; i >= 0; i -= 1) {
        const hocEntry = hocEntries[i];
        const nextInner = current;
        current = () =>
          h(
            EntryBoundary,
            {
              key: `hoc:${hocEntry.key}`,
              slotName: props.hoc ?? props.name,
              entry: hocEntry,
              registry: props.registry,
              abdicate: false,
              renderNode: () => h(hocEntry.component, ownerProps, {default: nextInner}),
            },
            {fallback: nextInner},
          );
      }
      return current();
    }

    return () => wrapWithHoc(renderInner);
  },
});
</script>
