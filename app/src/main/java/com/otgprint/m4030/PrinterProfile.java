package com.otgprint.m4030;

import android.content.SharedPreferences;

import java.util.Locale;

/**
 * 어떤 언어로 프린터에 보낼지 결정.
 * 기본(실험실 꺼짐): M4030ND 방식 = PCL5 + PJL.
 * 실험실 켜짐: 프린터의 Device ID 에 적힌 지원 언어(CMD)를 보고 자동 선택하거나 직접 지정.
 */
public final class PrinterProfile {
    public static final int LANG_PCL = 0, LANG_PS = 1, LANG_IPP = 2;
    public static final String PREF_LABS = "labs_enabled", PREF_LANG = "labs_lang";  // 0 자동, 1 PCL, 2 PS, 3 IPP

    public final int lang;
    public final boolean pjl;
    public final String model, maker, cmd;
    /** 사용자에게 보여줄 경고 (없으면 빈 문자열) */
    public final String note;

    private PrinterProfile(int lang, boolean pjl, String maker, String model, String cmd, String note, boolean ipp) {
        this.lang = lang; this.pjl = pjl; this.maker = maker; this.model = model; this.cmd = cmd; this.note = note;
        this.ippAvailable = ipp;
    }

    /** IPP-over-USB(드라이버 없는 인쇄) 를 지원하는 장치인지 */
    public final boolean ippAvailable;

    public String langName() { return lang == LANG_IPP ? "IPP (드라이버 없음)" : lang == LANG_PS ? "PostScript" : "PCL"; }
    public boolean isIpp() { return lang == LANG_IPP; }

    public String displayName() {
        if (model.isEmpty()) return "";
        return maker.isEmpty() || model.toLowerCase(Locale.ROOT).startsWith(maker.toLowerCase(Locale.ROOT))
                ? model : maker + " " + model;
    }

    /** Device ID 의 KEY:VALUE; 항목 찾기 (긴 이름/짧은 이름 모두) */
    static String field(String id, String... keys) {
        if (id == null) return "";
        for (String part : id.split(";")) {
            int c = part.indexOf(':');
            if (c <= 0) continue;
            String k = part.substring(0, c).trim().toUpperCase(Locale.ROOT);
            for (String key : keys) if (k.equals(key)) return part.substring(c + 1).trim();
        }
        return "";
    }

    public static boolean isM4030(String deviceId) {
        String mdl = field(deviceId, "MDL", "MODEL").toUpperCase(Locale.ROOT);
        return mdl.contains("M403");
    }

    public static PrinterProfile resolve(SharedPreferences prefs, String deviceId) { return resolve(prefs, deviceId, false); }

    public static PrinterProfile resolve(SharedPreferences prefs, String deviceId, boolean ipp) {
        return resolve(prefs, deviceId, ipp, false);
    }

    /** @param ippColor IPP 로 물어봤을 때 컬러 인쇄가 된다고 답한 프린터 */
    public static PrinterProfile resolve(SharedPreferences prefs, String deviceId, boolean ipp, boolean ippColor) {
        String maker = field(deviceId, "MFG", "MANUFACTURER");
        String model = field(deviceId, "MDL", "MODEL");
        String cmd = field(deviceId, "CMD", "COMMAND SET").toUpperCase(Locale.ROOT);
        boolean labs = prefs.getBoolean(PREF_LABS, false);
        if (!labs) return new PrinterProfile(LANG_PCL, true, maker, model, cmd, "", ipp);

        boolean hasPcl5 = false, hasPclXl = false, hasPs = false;
        for (String t : cmd.split("[,\\s]+")) {
            if (t.equals("PCL") || t.startsWith("PCL5") || t.equals("PCL4")) hasPcl5 = true;
            else if (t.equals("PCLXL") || t.equals("PCL6") || t.equals("PCL-XL")) hasPclXl = true;
            else if (t.startsWith("POSTSCRIPT") || t.equals("PS") || t.equals("PS2") || t.equals("PS3")
                    || t.startsWith("BR-SCRIPT") || t.startsWith("BRSCRIPT") || t.startsWith("KPDL")) hasPs = true;
        }
        boolean hasPcl = hasPcl5 || hasPclXl;
        boolean hasPjl = cmd.isEmpty() || cmd.contains("PJL");
        int choice = prefs.getInt(PREF_LANG, 0);
        int lang;
        String note = "";
        if (choice == 1) lang = LANG_PCL;
        else if (choice == 2) lang = LANG_PS;
        else if (choice == 3) lang = LANG_IPP;
        else if (ipp && ippColor) lang = LANG_IPP;       // 자동: 컬러 + IPP 면 컬러로 인쇄할 수 있는 IPP 우선
        else if (hasPcl5) lang = LANG_PCL;
        else if (hasPs) lang = LANG_PS;
        else if (ipp) lang = LANG_IPP;
        else lang = LANG_PCL;

        if (lang == LANG_IPP) {
            note = ipp ? "" : "이 프린터는 IPP-over-USB를 지원하지 않는 것 같아요. 인쇄되지 않을 수 있어요.";
        } else if (cmd.isEmpty()) {
            note = "프린터가 지원 언어를 알려주지 않았어요. PCL로 시도합니다.";
        } else if (lang == LANG_PCL && !hasPcl5) {
            note = hasPcl ? "이 프린터는 PCL6(XL)만 지원할 수 있어요. 안 되면 PostScript를 골라 보세요."
                    : "지원 언어 목록(" + cmd + ")에 PCL이 없어 인쇄되지 않을 수 있어요.";
        } else if (lang == LANG_PS && !hasPs) {
            note = "지원 언어 목록(" + cmd + ")에 PostScript가 없어 인쇄되지 않을 수 있어요.";
        }
        if (lang != LANG_IPP && !hasPcl5 && !hasPs && !cmd.isEmpty())
            note = ipp ? "이 프린터는 PCL/PostScript가 없어요. 출력 방식을 'IPP'로 바꾸면 인쇄할 수 있어요."
                    : "이 프린터는 전용 언어(GDI 등)만 쓰고 IPP-over-USB도 없어 지원되지 않을 가능성이 높아요. (" + cmd + ")";
        return new PrinterProfile(lang, hasPjl, maker, model, cmd, note, ipp);
    }
}
