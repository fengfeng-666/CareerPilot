<script setup lang="ts">
import { computed, nextTick, ref } from "vue";
import { newId } from "../domain";
import type { ResumeContent, StudyStatus } from "../domain";
import type { ResumeSection } from "../resumeSections";

const props = withDefaults(defineProps<{
  content: ResumeContent;
  errors?: Record<string, string>;
  disabled?: boolean;
  prefix?: string;
  section?: ResumeSection;
}>(), {
  errors: () => ({}),
  disabled: false,
});
const emit = defineEmits<{ change: [content: ResumeContent] }>();

type CollectionKey = Exclude<ResumeSection, "basic">;
type FieldType = "text" | "email" | "tel" | "url" | "date" | "textarea";
interface Field {
  path: string;
  label: string;
  value: string;
  type: FieldType;
  required?: boolean;
  nullable?: boolean;
  options?: readonly { value: string; label: string }[];
}
interface StringList {
  path: string;
  title: string;
  itemLabel: string;
  values: readonly string[];
}
interface Entry {
  id: string;
  path: string;
  title: string;
  hasContent: boolean;
  fields: Field[];
  lists: StringList[];
}
interface Collection {
  key: CollectionKey;
  title: string;
  entries: Entry[];
}

const studyStatusOptions: readonly { value: StudyStatus; label: string }[] = [
  { value: "UNKNOWN", label: "未知" },
  { value: "IN_STUDY", label: "在读" },
  { value: "GRADUATED", label: "已毕业" },
  { value: "OTHER", label: "其他" },
];
const root = ref<HTMLDivElement | null>(null);
const instanceId = newId();
const baseId = computed(() => `${props.prefix ? `${props.prefix}-` : ""}resume-editor-${instanceId}`);
const fieldId = (path: string) => `${baseId.value}-${path}`;
const hasText = (value: string | null) => Boolean(value?.trim());

function field(
  path: string, label: string, value: string | null,
  type: FieldType = "text", nullable = false,
): Field {
  return { path, label, value: value ?? "", type, nullable };
}
const contactFields = computed(() => [
  field("basic.contact.email", "电子邮箱（选填）", props.content.basic.contact.email, "email", true),
  field("basic.contact.phone", "电话（选填）", props.content.basic.contact.phone, "tel", true),
]);
const collections = computed<Collection[]>(() => [
  {
    key: "education", title: "教育经历",
    entries: props.content.education.map((entry, index) => {
      const path = `education.${index}`;
      return {
        id: entry.id, path, title: `教育 ${index + 1}`,
        hasContent: [entry.school, entry.major, entry.degree, entry.startDate, entry.endDate].some(hasText)
          || entry.studyStatus !== "UNKNOWN",
        fields: [
          field(`${path}.school`, "学校", entry.school),
          field(`${path}.major`, "专业", entry.major),
          field(`${path}.degree`, "学历 / 学位", entry.degree),
          { ...field(`${path}.studyStatus`, "就读状态", entry.studyStatus), options: studyStatusOptions },
          field(`${path}.startDate`, "开始日期", entry.startDate, "date", true),
          field(`${path}.endDate`, "结束日期", entry.endDate, "date", true),
        ],
        lists: [],
      };
    }),
  },
  {
    key: "skills", title: "技能",
    entries: props.content.skills.map((entry, index) => {
      const path = `skills.${index}`;
      return {
        id: entry.id, path, title: `技能 ${index + 1}`,
        hasContent: [entry.name, entry.selfReportedLevel, entry.practiceDescription].some(hasText),
        fields: [
          field(`${path}.name`, "技能名称", entry.name),
          field(`${path}.selfReportedLevel`, "自述熟练程度", entry.selfReportedLevel),
          field(`${path}.practiceDescription`, "实践说明", entry.practiceDescription, "textarea"),
        ],
        lists: [],
      };
    }),
  },
  {
    key: "projects", title: "项目经历",
    entries: props.content.projects.map((entry, index) => {
      const path = `projects.${index}`;
      return {
        id: entry.id, path, title: `项目 ${index + 1}`,
        hasContent: [entry.name, entry.goal, entry.role, entry.work, ...entry.technologies, ...entry.outcomes].some(hasText),
        fields: [
          field(`${path}.name`, "项目名称", entry.name),
          field(`${path}.goal`, "项目目标", entry.goal, "textarea"),
          field(`${path}.role`, "承担角色", entry.role),
          field(`${path}.work`, "实际工作", entry.work, "textarea"),
        ],
        lists: [
          { path: `${path}.technologies`, title: "使用技术", itemLabel: "技术", values: entry.technologies },
          { path: `${path}.outcomes`, title: "成果", itemLabel: "成果", values: entry.outcomes },
        ],
      };
    }),
  },
  {
    key: "experiences", title: "实践与工作经历",
    entries: props.content.experiences.map((entry, index) => {
      const path = `experiences.${index}`;
      return {
        id: entry.id, path, title: `经历 ${index + 1}`,
        hasContent: [entry.type, entry.organization, entry.role, entry.work, entry.startDate, entry.endDate,
          ...entry.outcomes].some(hasText),
        fields: [
          field(`${path}.type`, "经历类型", entry.type),
          field(`${path}.organization`, "组织 / 单位", entry.organization),
          field(`${path}.role`, "承担角色", entry.role),
          field(`${path}.work`, "实际工作", entry.work, "textarea"),
          field(`${path}.startDate`, "开始日期", entry.startDate, "date", true),
          field(`${path}.endDate`, "结束日期", entry.endDate, "date", true),
        ],
        lists: [{ path: `${path}.outcomes`, title: "成果", itemLabel: "成果", values: entry.outcomes }],
      };
    }),
  },
  {
    key: "links", title: "链接",
    entries: props.content.links.map((entry, index) => {
      const path = `links.${index}`;
      return {
        id: entry.id, path, title: `链接 ${index + 1}`,
        hasContent: [entry.label, entry.url].some(hasText),
        fields: [
          field(`${path}.label`, "链接名称", entry.label),
          field(`${path}.url`, "链接地址", entry.url, "url"),
        ],
        lists: [],
      };
    }),
  },
]);
const visibleCollections = computed(() =>
  collections.value.filter((collection) => !props.section || props.section === collection.key));

// ResumeContent is JSON data. Clone both the root and assigned value so emitted
// objects contain no Vue proxies or references into the parent's content.
function change(path: string, value: unknown): void {
  if (props.disabled) return;
  const next: ResumeContent = JSON.parse(JSON.stringify(props.content));
  const keys = path.split(".");
  let target = next as unknown as Record<string, unknown>;
  for (const key of keys.slice(0, -1)) target = target[key] as Record<string, unknown>;
  target[keys[keys.length - 1]!] = JSON.parse(JSON.stringify(value));
  emit("change", next);
}
function inputValue(event: Event): string {
  return (event.target as HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement).value;
}
function editField(item: Field, event: Event): void {
  const value = inputValue(event);
  if (item.options && !item.options.some((option) => option.value === value)) return;
  change(item.path, item.nullable ? value || null : value);
}
function confirmRemoval(hasContent: boolean, label: string): boolean {
  return !hasContent || window.confirm(`删除${label}？仅移除当前未保存的编辑内容，不会删除已保存的简历。`);
}
async function focusPath(path: string): Promise<void> {
  await nextTick();
  if (props.disabled) return;
  const element = document.getElementById(fieldId(path));
  if (!element || !root.value?.contains(element)) return;
  const control = element.matches("input,textarea,select,button:not(:disabled)")
    ? element : element.querySelector<HTMLElement>("input,textarea,select");
  (control as HTMLElement | null)?.focus();
}
function addEntry(key: CollectionKey): void {
  if (props.disabled) return;
  const index = props.content[key].length;
  switch (key) {
    case "education":
      change(key, [...props.content.education, {
        id: newId(), school: "", major: "", degree: "", studyStatus: "UNKNOWN", startDate: null, endDate: null,
      }]);
      break;
    case "skills":
      change(key, [...props.content.skills, { id: newId(), name: "", selfReportedLevel: "", practiceDescription: "" }]);
      break;
    case "projects":
      change(key, [...props.content.projects, {
        id: newId(), name: "", goal: "", role: "", technologies: [], work: "", outcomes: [],
      }]);
      break;
    case "experiences":
      change(key, [...props.content.experiences, {
        id: newId(), type: "", organization: "", role: "", work: "", outcomes: [], startDate: null, endDate: null,
      }]);
      break;
    case "links":
      change(key, [...props.content.links, { id: newId(), label: "", url: "" }]);
      break;
  }
  void focusPath(`${key}.${index}`);
}
function removeEntry(key: CollectionKey, entry: Entry, index: number): void {
  if (props.disabled || !confirmRemoval(entry.hasContent, entry.title)) return;
  const values = props.content[key].filter((_, itemIndex) => itemIndex !== index);
  change(key, values);
  void focusPath(values.length ? `${key}.${Math.min(index, values.length - 1)}` : `${key}-add`);
}
function addString(list: StringList): void {
  if (props.disabled) return;
  change(list.path, [...list.values, ""]);
  void focusPath(`${list.path}.${list.values.length}`);
}
function removeString(list: StringList, index: number): void {
  if (props.disabled || !confirmRemoval(hasText(list.values[index] ?? ""), `${list.itemLabel} ${index + 1}`)) return;
  const values = list.values.filter((_, itemIndex) => itemIndex !== index);
  change(list.path, values);
  void focusPath(values.length ? `${list.path}.${Math.min(index, values.length - 1)}` : `${list.path}-add`);
}
</script>

<template>
  <div ref="root" class="resume-editor">
    <section
      v-if="!section || section === 'basic'"
      class="editor-section"
      :aria-labelledby="fieldId('basic-heading')"
      :aria-invalid="errors.basic ? true : undefined"
      :aria-describedby="errors.basic ? fieldId('basic-error') : undefined"
    >
      <div class="entry-heading"><h2 :id="fieldId('basic-heading')">基本信息</h2></div>
      <p v-if="errors.basic" :id="fieldId('basic-error')" class="field-error">{{ errors.basic }}</p>
      <div class="form-grid">
        <div class="field">
          <label :for="fieldId('basic.displayName')">展示名（必填）</label>
          <input
            :id="fieldId('basic.displayName')"
            type="text"
            :value="content.basic.displayName"
            :disabled="disabled"
            required
            :maxlength="4000"
            :aria-invalid="errors['basic.displayName'] ? true : undefined"
            :aria-describedby="errors['basic.displayName'] ? fieldId('basic.displayName-error') : undefined"
            @input="change('basic.displayName', inputValue($event))"
          />
          <p v-if="errors['basic.displayName']" :id="fieldId('basic.displayName-error')" class="field-error">
            {{ errors['basic.displayName'] }}
          </p>
        </div>
        <div
          class="form-grid"
          role="group"
          aria-label="联系方式"
          :aria-invalid="errors['basic.contact'] ? true : undefined"
          :aria-describedby="errors['basic.contact'] ? fieldId('basic.contact-error') : undefined"
        >
          <div v-for="item in contactFields" :key="item.path" class="field">
            <label :for="fieldId(item.path)">{{ item.label }}</label>
            <input
              :id="fieldId(item.path)"
              :type="item.type"
              :value="item.value"
              :disabled="disabled"
              :maxlength="4000"
              :aria-invalid="errors[item.path] ? true : undefined"
              :aria-describedby="errors[item.path] ? `${fieldId(item.path)}-error` : undefined"
              @input="editField(item, $event)"
            />
            <p v-if="errors[item.path]" :id="`${fieldId(item.path)}-error`" class="field-error">{{ errors[item.path] }}</p>
          </div>
          <p v-if="errors['basic.contact']" :id="fieldId('basic.contact-error')" class="field-error">
            {{ errors['basic.contact'] }}
          </p>
        </div>
      </div>
    </section>

    <section
      v-for="collection in visibleCollections"
      :key="collection.key"
      class="editor-section"
      :aria-labelledby="`${fieldId(collection.key)}-heading`"
      :aria-invalid="errors[collection.key] ? true : undefined"
      :aria-describedby="errors[collection.key] ? `${fieldId(collection.key)}-error` : undefined"
    >
      <div class="entry-heading">
        <h2 :id="`${fieldId(collection.key)}-heading`">{{ collection.title }}</h2>
        <button
          :id="fieldId(`${collection.key}-add`)"
          type="button"
          class="btn btn-secondary"
          :disabled="disabled"
          @click="addEntry(collection.key)"
        >添加{{ collection.title }}</button>
      </div>
      <p v-if="errors[collection.key]" :id="`${fieldId(collection.key)}-error`" class="field-error">
        {{ errors[collection.key] }}
      </p>
      <div v-if="collection.entries.length === 0" class="editor-empty-callout">
        <p>当前尚未添加{{ collection.title }}条目。</p>
        <button
          type="button"
          class="btn btn-secondary btn-sm"
          :disabled="disabled"
          @click="addEntry(collection.key)"
        >+ 添加第一条{{ collection.title }}</button>
      </div>
      <div
        v-for="(entry, index) in collection.entries"
        :id="fieldId(entry.path)"
        :key="entry.id"
        class="entry"
        role="group"
        :aria-labelledby="`${fieldId(entry.path)}-heading`"
        :aria-invalid="errors[entry.path] ? true : undefined"
        :aria-describedby="errors[entry.path] ? `${fieldId(entry.path)}-error` : undefined"
      >
        <div class="entry-heading">
          <h3 :id="`${fieldId(entry.path)}-heading`">{{ entry.title }}</h3>
          <button type="button" class="btn btn-text" :disabled="disabled" @click="removeEntry(collection.key, entry, index)">
            删除{{ entry.title }}
          </button>
        </div>
        <p v-if="errors[entry.path]" :id="`${fieldId(entry.path)}-error`" class="field-error">{{ errors[entry.path] }}</p>
        <div class="form-grid">
          <div v-for="item in entry.fields" :key="item.path" class="field">
            <label :for="fieldId(item.path)">{{ item.label }}{{ item.required ? "（必填）" : "" }}</label>
            <select
              v-if="item.options"
              :id="fieldId(item.path)"
              :value="item.value"
              :disabled="disabled"
              :required="item.required"
              :aria-invalid="errors[item.path] ? true : undefined"
              :aria-describedby="errors[item.path] ? `${fieldId(item.path)}-error` : undefined"
              @change="editField(item, $event)"
            >
              <option v-for="option in item.options" :key="option.value" :value="option.value">{{ option.label }}</option>
            </select>
            <textarea
              v-else-if="item.type === 'textarea'"
              :id="fieldId(item.path)"
              :value="item.value"
              :disabled="disabled"
              :required="item.required"
              :maxlength="4000"
              :aria-invalid="errors[item.path] ? true : undefined"
              :aria-describedby="errors[item.path] ? `${fieldId(item.path)}-error` : undefined"
              @input="editField(item, $event)"
            />
            <input
              v-else
              :id="fieldId(item.path)"
              :type="item.type"
              :value="item.value"
              :disabled="disabled"
              :required="item.required"
              :maxlength="4000"
              :aria-invalid="errors[item.path] ? true : undefined"
              :aria-describedby="errors[item.path] ? `${fieldId(item.path)}-error` : undefined"
              @input="editField(item, $event)"
            />
            <p v-if="errors[item.path]" :id="`${fieldId(item.path)}-error`" class="field-error">{{ errors[item.path] }}</p>
          </div>
        </div>
        <div
          v-for="list in entry.lists"
          :key="list.path"
          class="editor-section"
          role="group"
          :aria-labelledby="`${fieldId(list.path)}-heading`"
          :aria-invalid="errors[list.path] ? true : undefined"
          :aria-describedby="errors[list.path] ? `${fieldId(list.path)}-error` : undefined"
        >
          <div class="entry-heading">
            <h4 :id="`${fieldId(list.path)}-heading`">{{ list.title }}</h4>
            <button
              :id="fieldId(`${list.path}-add`)"
              type="button"
              class="btn btn-secondary"
              :disabled="disabled"
              @click="addString(list)"
            >添加{{ list.itemLabel }}</button>
          </div>
          <p v-if="errors[list.path]" :id="`${fieldId(list.path)}-error`" class="field-error">{{ errors[list.path] }}</p>
          <div v-for="(value, itemIndex) in list.values" :key="`${fieldId(list.path)}-${itemIndex}`" class="entry">
            <div class="field">
              <label :for="fieldId(`${list.path}.${itemIndex}`)">{{ list.itemLabel }} {{ itemIndex + 1 }}</label>
              <textarea
                v-if="list.itemLabel === '成果'"
                :id="fieldId(`${list.path}.${itemIndex}`)"
                :value="value"
                :disabled="disabled"
                :maxlength="4000"
                :aria-invalid="errors[`${list.path}.${itemIndex}`] ? true : undefined"
                :aria-describedby="errors[`${list.path}.${itemIndex}`] ? `${fieldId(list.path)}.${itemIndex}-error` : undefined"
                @input="change(`${list.path}.${itemIndex}`, inputValue($event))"
              />
              <input
                v-else
                :id="fieldId(`${list.path}.${itemIndex}`)"
                type="text"
                :value="value"
                :disabled="disabled"
                :maxlength="4000"
                :aria-invalid="errors[`${list.path}.${itemIndex}`] ? true : undefined"
                :aria-describedby="errors[`${list.path}.${itemIndex}`] ? `${fieldId(list.path)}.${itemIndex}-error` : undefined"
                @input="change(`${list.path}.${itemIndex}`, inputValue($event))"
              />
              <p
                v-if="errors[`${list.path}.${itemIndex}`]"
                :id="`${fieldId(list.path)}.${itemIndex}-error`"
                class="field-error"
              >{{ errors[`${list.path}.${itemIndex}`] }}</p>
            </div>
            <button type="button" class="btn btn-text" :disabled="disabled" @click="removeString(list, itemIndex)">
              删除{{ list.itemLabel }} {{ itemIndex + 1 }}
            </button>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>
