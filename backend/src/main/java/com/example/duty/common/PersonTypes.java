package com.example.duty.common;

import java.util.List;
import java.util.Locale;

/**
 * 人员类别（增补 v2 §42）：{@code MANAGER}=管理人员 / {@code STAFF}=基层员工 / {@code null}=未分类。
 *
 * <p>落库只存两种 code，中文只用于展示、导出与导入识别；{@link #NONE} 仅作为筛选参数与下拉取值存在，
 * 不写库（未分类一律存 null）。
 */
public final class PersonTypes {

    public static final String MANAGER = "MANAGER";
    public static final String STAFF = "STAFF";
    /** 筛选参数里的「未分类」，不落库 */
    public static final String NONE = "NONE";

    /** §42.2 管理人员关键字，含「部门主管」这种被更长词包含的写法，按从长到短排 */
    private static final List<String> MANAGER_WORDS = List.of(
            "部门主管", "部门主管", "部门负责人", "组长", "专员", "助理", "助理", "主任",
            "分管领导", "分管领导", "处长", "科长", "队长");

    /** §42.2 基层员工关键字（「副组长」在「组长」之前，两者同类，顺序只为可读） */
    private static final List<String> STAFF_WORDS = List.of(
            "副组长", "组长", "基层员工", "见习", "见习", "初级", "中级", "高级", "高级");

    private PersonTypes() {
    }

    /**
     * 按「部职别」推断人员类别：管理人员关键字优先于基层员工关键字，都不命中返回 null（未分类）。
     */
    public static String infer(String position) {
        if (position == null || position.isBlank()) {
            return null;
        }
        for (String w : MANAGER_WORDS) {
            if (position.contains(w)) {
                return MANAGER;
            }
        }
        for (String w : STAFF_WORDS) {
            if (position.contains(w)) {
                return STAFF;
            }
        }
        return null;
    }

    /**
     * 解析「手工传入 / 导入单元格」的值：code 与中文都认，空白视为未分类（null）。
     *
     * @throws BizException 值不在 MANAGER/STAFF/NONE 之内时抛 400
     */
    public static String parse(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        switch (s.toUpperCase(Locale.ROOT)) {
            case MANAGER, "管理人员":
                return MANAGER;
            case STAFF, "基层员工":
                return STAFF;
            case NONE, "NULL", "未分类", "无", "-", "—", "全部":
                return null;
            default:
                throw new BizException(BizException.BAD_REQUEST,
                        "人员类别只能是 MANAGER(管理人员) / STAFF(基层员工) / NONE(未分类)，实际为：" + raw);
        }
    }

    /**
     * 解析列表筛选用值：空/全部 → null（不筛），{@code NONE} → {@link #NONE}（只筛未分类）。
     *
     * @throws BizException 非法值抛 400
     */
    public static String parseFilter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        String upper = s.toUpperCase(Locale.ROOT);
        if ("ALL".equals(upper)) {
            return null;
        }
        if (NONE.equals(upper) || "未分类".equals(s)) {
            return NONE;
        }
        return parse(s);
    }

    /** 该人员是否命中筛选值（{@code filter} 由 {@link #parseFilter} 产出，null 表示不筛）。 */
    public static boolean matches(String filter, String personType) {
        if (filter == null) {
            return true;
        }
        if (NONE.equals(filter)) {
            return personType == null || personType.isBlank();
        }
        return filter.equals(personType);
    }

    /** 展示中文：管理人员 / 基层员工 / 未分类。 */
    public static String text(String code) {
        if (MANAGER.equals(code)) {
            return "管理人员";
        }
        return STAFF.equals(code) ? "基层员工" : "未分类";
    }

    /** 导出中文：管理人员 / 基层员工 / 空串（增补 v2 §42.4 要求未分类写空）。 */
    public static String excelText(String code) {
        if (MANAGER.equals(code)) {
            return "管理人员";
        }
        return STAFF.equals(code) ? "基层员工" : "";
    }
}
