export const resumeSections = [
  { key: "basic", label: "基本信息" },
  { key: "education", label: "教育经历" },
  { key: "skills", label: "专业技能" },
  { key: "projects", label: "项目经历" },
  { key: "experiences", label: "实习与其他经历" },
  { key: "links", label: "作品链接" },
] as const;

export type ResumeSection = typeof resumeSections[number]["key"];
