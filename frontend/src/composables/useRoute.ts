import { onMounted, onUnmounted, ref } from "vue";

export const titles = {
  home: "总览", resume: "我的简历", import: "导入简历", task: "分析进度",
  profile: "能力画像", directions: "方向探索", privacy: "资料与隐私", models: "模型配置",
} as const;
export type Route = keyof typeof titles;
export const navigate = (route: Route) => { window.location.hash = route; };

export function useRoute() {
  const read = (): Route => {
    const key = window.location.hash.slice(1);
    return Object.hasOwn(titles, key) ? key as Route : "home";
  };
  const route = ref(read());
  const update = () => {
    route.value = read();
    window.scrollTo(0, 0);
  };
  onMounted(() => window.addEventListener("hashchange", update));
  onUnmounted(() => window.removeEventListener("hashchange", update));
  return route;
}
