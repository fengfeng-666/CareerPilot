package com.careerpilot.pdf;

import com.careerpilot.common.JsonCodec;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Deliberately conservative. This is not a general-purpose layout or semantic parser. */
@Component
public class ResumeDraftParser {
    private final JsonCodec json;

    public ResumeDraftParser(JsonCodec json) {
        this.json = json;
    }

    public record Draft(JsonNode content, List<Map<String, Object>> sources,
                        Map<String, List<String>> fieldSources, String message) {}

    private record Line(String text, String source) {}

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(?:\\+86[ -]?)?1[3-9]\\d{9}(?!\\d)");
    private static final Pattern KNOWN_SKILLS = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(?:JavaScript|TypeScript|Python|Java|C\\+\\+|C#|SQL|MySQL|PostgreSQL|Redis|Spring(?:\\s+Boot)?|Vue(?:\\s*3)?|React|Docker|Git|Linux|Go)(?![A-Za-z0-9_])");

    public Draft parse(PdfTextExtractor.Extracted extracted) {
        var sources = new ArrayList<Map<String, Object>>();
        var lines = new ArrayList<Line>();
        for (var page : extracted.pages()) {
            String text = page.text();
            int part = 0;
            for (int start = 0; start < text.length();) {
                int end = Math.min(start + 1000, text.length());
                if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
                String snippet = text.substring(start, end);
                String source = id();
                sources.add(Map.of("id", source, "originType", "FILE_EXTRACT", "text", snippet,
                        "locator", "第 " + page.number() + " 页 · 片段 " + (++part), "derivedFromSourceIds", List.of()));
                for (String line : snippet.split("\\n")) if (!line.isBlank()) lines.add(new Line(line.strip(), source));
                start = end;
            }
        }
        var contact = new LinkedHashMap<String, Object>();
        contact.put("email", null);
        contact.put("phone", null);
        var basic = new LinkedHashMap<String, Object>();
        basic.put("displayName", "");
        basic.put("contact", contact);
        var education = new ArrayList<Map<String, Object>>();
        var skills = new ArrayList<Map<String, Object>>();
        var projects = new ArrayList<Map<String, Object>>();
        var experiences = new ArrayList<Map<String, Object>>();
        var links = new ArrayList<Map<String, Object>>();
        var fields = new LinkedHashMap<String, List<String>>();
        var seenSkills = new HashSet<String>();
        var seenLinks = new HashSet<String>();
        String section = "";
        Map<String, Object> school = null, project = null, experience = null;
        for (var line : lines) {
            String text = line.text();
            String compact = text.replaceAll("[\\s：:]", "");
            if (Set.of("教育经历", "教育背景", "Education").contains(compact)) { section = "education"; continue; }
            if (Set.of("专业技能", "技能", "技能清单", "Skills").contains(compact)) { section = "skills"; continue; }
            if (Set.of("项目经历", "项目经验", "Projects").contains(compact)) { section = "projects"; project = null; continue; }
            if (Set.of("实习经历", "工作经历", "工作经验", "Experience").contains(compact)) { section = "experiences"; experience = null; continue; }
            if (Set.of("自我评价", "个人总结", "获奖经历", "证书").contains(compact)) { section = "other"; continue; }
            String name = labeled(text, "姓名", "展示名", "Name");
            if (name != null && basic.get("displayName").equals(""))
                put(basic, "displayName", shortText(name), "/content/basic", line, fields);
            var email = EMAIL.matcher(text);
            if (contact.get("email") == null && email.find())
                put(contact, "email", email.group(), "/content/basic/contact", line, fields);
            var phone = PHONE.matcher(text);
            if (contact.get("phone") == null && phone.find())
                put(contact, "phone", phone.group(), "/content/basic/contact", line, fields);

            String schoolName = labeled(text, "学校", "院校", "School");
            if (schoolName == null && section.equals("education")) {
                var match = Pattern.compile("([\\p{IsHan}A-Za-z·]{2,40}(?:大学|学院))").matcher(text);
                if (match.find()) schoolName = match.group(1);
            }
            if (schoolName != null && education.size() < 50) {
                school = entry("school", "", "major", "", "degree", "", "studyStatus", "UNKNOWN", "startDate", null, "endDate", null);
                education.add(school);
                put(school, "school", shortText(schoolName), prefix("education", school), line, fields);
                section = "education";
            }
            if (section.equals("education") && school != null) {
                labels(school, prefix("education", school), line, fields,
                        Map.of("major", List.of("专业", "Major"), "degree", List.of("学历", "学位", "Degree")));
                if (text.contains("在读")) put(school, "studyStatus", "IN_STUDY", prefix("education", school), line, fields);
                else if (text.contains("已毕业")) put(school, "studyStatus", "GRADUATED", prefix("education", school), line, fields);
                dates(school, prefix("education", school), line, fields);
            }
            String skillText = labeled(text, "技能", "技术栈");
            if (section.equals("skills") || skillText != null) {
                var match = KNOWN_SKILLS.matcher(skillText == null ? text : skillText);
                while (match.find() && skills.size() < 50) {
                    String value = match.group();
                    if (!seenSkills.add(value.toLowerCase(Locale.ROOT))) continue;
                    var skill = entry("name", "", "selfReportedLevel", "", "practiceDescription", "");
                    skills.add(skill);
                    put(skill, "name", value, prefix("skills", skill), line, fields);
                }
            }
            String projectName = labeled(text, "项目名称", "项目名", "Project");
            if (projectName != null && projects.size() < 50) {
                project = entry("name", "", "goal", "", "role", "", "technologies", new ArrayList<>(), "work", "", "outcomes", new ArrayList<>());
                projects.add(project);
                section = "projects";
                put(project, "name", shortText(projectName), prefix("projects", project), line, fields);
            } else if (section.equals("projects") && project != null) {
                var names = Map.of("goal", List.of("项目目标", "目标"), "role", List.of("本人职责", "角色"),
                        "work", List.of("做过的工作", "工作内容", "项目描述"));
                if (!labels(project, prefix("projects", project), line, fields, names))
                    append(project, "work", text, prefix("projects", project), line, fields);
            }
            String organization = labeled(text, "公司", "实习单位", "组织");
            if (organization != null && experiences.size() < 50) {
                experience = entry("type", "", "organization", "", "role", "", "work", "", "outcomes", new ArrayList<>(),
                        "startDate", null, "endDate", null);
                experiences.add(experience);
                section = "experiences";
                put(experience, "organization", shortText(organization), prefix("experiences", experience), line, fields);
            } else if (section.equals("experiences") && experience != null) {
                if (!labels(experience, prefix("experiences", experience), line, fields,
                        Map.of("role", List.of("职位", "岗位"), "type", List.of("经历类型"), "work", List.of("工作内容", "实习内容"))))
                    append(experience, "work", text, prefix("experiences", experience), line, fields);
                dates(experience, prefix("experiences", experience), line, fields);
            }
            var url = Pattern.compile("https?://[^\\s<>\"，。；）)]+").matcher(text);
            while (url.find() && links.size() < 50) {
                String value = url.group();
                try {
                    if (java.net.URI.create(value).getHost() == null || !seenLinks.add(value)) continue;
                } catch (IllegalArgumentException invalid) {
                    continue;
                }
                var link = entry("label", "", "url", "");
                links.add(link);
                put(link, "url", value, prefix("links", link), line, fields);
            }
        }
        var content = new LinkedHashMap<String, Object>();
        content.put("basic", basic);
        content.put("education", education);
        content.put("skills", skills);
        content.put("projects", projects);
        content.put("experiences", experiences);
        content.put("links", links);
        String message = "已提取文字并按保守规则生成草稿。请逐项核对；未识别内容保留在原文中，双栏阅读顺序可能不准确。";
        if (basic.get("displayName").equals("")) message += " 未找到明确的姓名标签，请填写展示名。";
        if (extracted.emptyPages()) message += " 部分页面没有足够文字，图片内容未识别。";
        return new Draft(json.read(json.write(content)), sources, fields, message);
    }

    private static String id() { return UUID.randomUUID().toString(); }
    private static String shortText(String value) { return value.substring(0, Math.min(value.length(), 1000)).strip(); }
    private static String prefix(String collection, Map<String, Object> entry) { return "/content/" + collection + "/" + entry.get("id"); }

    private static Map<String, Object> entry(Object... values) {
        var entry = new LinkedHashMap<String, Object>();
        entry.put("id", id());
        for (int i = 0; i < values.length; i += 2) entry.put((String) values[i], values[i + 1]);
        return entry;
    }

    private static String labeled(String text, String... labels) {
        for (String label : labels) {
            var match = Pattern.compile("^\\s*" + Pattern.quote(label) + "\\s*[:：]\\s*(.+)$", Pattern.CASE_INSENSITIVE).matcher(text);
            if (match.find()) return match.group(1).strip();
        }
        return null;
    }

    private static void put(Map<String, Object> target, String field, String value, String prefix, Line line, Map<String, List<String>> fields) {
        target.put(field, value);
        fields.put(prefix + "/" + field, List.of(line.source()));
    }

    private static void append(Map<String, Object> target, String field, String value, String prefix, Line line, Map<String, List<String>> fields) {
        String current = (String) target.get(field);
        if (current.length() + value.length() + 1 > 4000) return;
        target.put(field, current.isEmpty() ? value : current + "\n" + value);
        var refs = new ArrayList<>(fields.getOrDefault(prefix + "/" + field, List.of()));
        if (!refs.contains(line.source())) refs.add(line.source());
        fields.put(prefix + "/" + field, refs);
    }

    private static boolean labels(Map<String, Object> target, String prefix, Line line, Map<String, List<String>> fields, Map<String, List<String>> labels) {
        for (var entry : labels.entrySet()) {
            String value = labeled(line.text(), entry.getValue().toArray(String[]::new));
            if (value != null) {
                put(target, entry.getKey(), shortText(value), prefix, line, fields);
                return true;
            }
        }
        return false;
    }

    private static void dates(Map<String, Object> target, String prefix, Line line, Map<String, List<String>> fields) {
        for (String field : List.of("startDate", "endDate")) {
            String value = labeled(line.text(), field.equals("startDate") ? "开始日期" : "结束日期");
            if (value == null) continue;
            try {
                java.time.LocalDate.parse(value);
                put(target, field, value, prefix, line, fields);
            } catch (java.time.format.DateTimeParseException ignored) {
                // Never invent a day for year/month dates.
            }
        }
    }
}
