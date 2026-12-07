<script lang="ts">
// Shared ownership keeps nested dialogs from unlocking the background early.
const scrollOwners = new Set<HTMLDialogElement>();
let savedOverflow: {
  element: HTMLElement;
  properties: { name: string; value: string; priority: string }[];
}[] = [];

function lockScroll(dialog: HTMLDialogElement): void {
  if (scrollOwners.size === 0) {
    savedOverflow = [document.documentElement, document.body].map((element) => ({
      element,
      properties: ["overflow", "overflow-x", "overflow-y"].map((name) => ({
        name,
        value: element.style.getPropertyValue(name),
        priority: element.style.getPropertyPriority(name),
      })),
    }));
    for (const { element } of savedOverflow) element.style.setProperty("overflow", "hidden", "important");
  }
  scrollOwners.add(dialog);
}
function unlockScroll(dialog: HTMLDialogElement): void {
  scrollOwners.delete(dialog);
  if (scrollOwners.size !== 0) return;
  for (const { element, properties } of savedOverflow) {
    element.style.removeProperty("overflow");
    for (const { name, value, priority } of properties) {
      if (value) element.style.setProperty(name, value, priority);
    }
  }
  savedOverflow = [];
}
</script>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { newId } from "../domain";

const props = withDefaults(defineProps<{
  title: string;
  busy?: boolean;
  returnFocus?: HTMLElement | null;
}>(), { busy: false });
const emit = defineEmits<{ close: [] }>();
defineSlots<{ default?: () => unknown }>();

const dialog = ref<HTMLDialogElement | null>(null);
const titleId = `dialog-title-${newId()}`;
let origin: HTMLElement | null = null;
let backdropPress = false;
let disposed = false;

function controls(): HTMLElement[] {
  return Array.from(dialog.value?.querySelectorAll<HTMLElement>(
    'a[href],button,input,textarea,select,[tabindex],[contenteditable="true"]',
  ) ?? []).filter((control) => !control.matches(":disabled")
    && !control.closest("[inert], [hidden]")
    && control.tabIndex >= 0 && control.getClientRects().length > 0
    && getComputedStyle(control).visibility !== "hidden");
}
function isTopDialog(): boolean {
  return Boolean(dialog.value?.open && Array.from(scrollOwners).at(-1) === dialog.value);
}
function containFocus(): void {
  if (disposed || !isTopDialog()) return;
  const active = document.activeElement;
  if (active === dialog.value) return;
  const available = controls();
  if (active instanceof HTMLElement && available.includes(active)) return;
  (available.find((control) => control.hasAttribute("autofocus")) ?? available[0] ?? dialog.value)?.focus();
}
function onFocusIn(): void {
  containFocus();
}
function onKeyDown(event: KeyboardEvent): void {
  if (event.key !== "Tab" || !isTopDialog()) return;
  const available = controls();
  const first = available[0];
  const last = available.at(-1);
  const active = document.activeElement;
  if (!first) {
    event.preventDefault();
    dialog.value?.focus();
  } else if (event.shiftKey && (active === first || active === dialog.value || !available.includes(active as HTMLElement))) {
    event.preventDefault();
    last?.focus();
  } else if (!event.shiftKey && (active === last || active === dialog.value || !available.includes(active as HTMLElement))) {
    event.preventDefault();
    first.focus();
  }
}
function requestClose(): void {
  if (!props.busy && !disposed) emit("close");
}
function outside(event: MouseEvent | PointerEvent): boolean {
  if (!dialog.value || event.target !== dialog.value) return false;
  const rect = dialog.value.getBoundingClientRect();
  return event.clientX < rect.left || event.clientX > rect.right
    || event.clientY < rect.top || event.clientY > rect.bottom;
}
function onPointerDown(event: PointerEvent): void {
  backdropPress = event.button === 0 && outside(event);
}
function onBackdropClick(event: MouseEvent): void {
  const shouldClose = backdropPress && outside(event);
  backdropPress = false;
  if (shouldClose) requestClose();
}
async function onNativeClose(): Promise<void> {
  if (disposed) return;
  if (!props.busy) {
    requestClose();
    return;
  }
  // A slotted form with method="dialog" must not bypass the busy close guard.
  await nextTick();
  if (!disposed && dialog.value && !dialog.value.open) {
    dialog.value.showModal();
    containFocus();
  }
}

onMounted(() => {
  const element = dialog.value;
  if (!element) return;
  origin = props.returnFocus ?? (document.activeElement instanceof HTMLElement ? document.activeElement : null);
  element.showModal();
  lockScroll(element);
  document.addEventListener("focusin", onFocusIn, true);
  containFocus();
});
watch(() => props.busy, () => {
  backdropPress = false;
  void nextTick(containFocus);
}, { flush: "post" });
onBeforeUnmount(() => {
  disposed = true;
  document.removeEventListener("focusin", onFocusIn, true);
  if (dialog.value) {
    dialog.value.close();
    unlockScroll(dialog.value);
  }
  const target = props.returnFocus ?? origin;
  if (target?.isConnected && !target.matches(":disabled") && !target.closest("[inert], [hidden]")) {
    target.focus();
  } else {
    const remaining = Array.from(scrollOwners).at(-1);
    (remaining ?? document.getElementById("main"))?.focus();
  }
});
</script>

<template>
  <dialog
    ref="dialog"
    tabindex="-1"
    :aria-labelledby="titleId"
    :aria-busy="busy"
    @cancel.prevent="requestClose"
    @close="onNativeClose"
    @keydown="onKeyDown"
    @pointerdown="onPointerDown"
    @pointercancel="backdropPress = false"
    @click="onBackdropClick"
  >
    <header class="dialog-header">
      <h2 :id="titleId">{{ title }}</h2>
      <button type="button" class="btn btn-text" :disabled="busy" aria-label="关闭" @click="requestClose">关闭</button>
    </header>
    <div class="dialog-content"><slot /></div>
  </dialog>
</template>
