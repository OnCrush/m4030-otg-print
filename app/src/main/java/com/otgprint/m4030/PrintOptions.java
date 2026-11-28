package com.otgprint.m4030;

import android.content.SharedPreferences;

/** 인쇄 설정 값 묶음 (저장/복원 포함) */
public class PrintOptions {
    public static final String[] PAPER_NAMES = {"A4", "B5", "A5", "Letter", "Legal"};
    private static final int[] PAPER_CODE = {26, 45, 25, 2, 3};
    /** 실제 용지 크기 (300dpi 기준 점 수) */
    private static final int[] PHYS_W = {2480, 2150, 1748, 2550, 2550};
    private static final int[] PHYS_H = {3508, 3035, 2480, 3300, 4200};
    /** PCL 논리 페이지의 왼쪽 시작 위치 (약 0.24인치) */
    static final int LEFT_OFFSET = 71;

    public int paper = 0;          // PAPER_NAMES 인덱스
    public int duplex = 0;         // 0 단면, 1 양면 긴 쪽, 2 양면 짧은 쪽
    public int nup = 1;            // 모아찍기 1, 2, 4
    public int orientation = 0;    // 0 자동, 1 세로, 2 가로
    public int scale = 0;          // 0 용지에 맞춤, 1 실제 크기
    public int parity = 0;         // 0 전체, 1 홀수만, 2 짝수만
    public int copies = 1;
    public int bright = PclWriter.DEFAULT_LEVEL;
    public boolean reverse, collate = true, tonerSave, photo, dark;
    /** 컬러 인쇄 (IPP 잉크젯 등 컬러 프린터에서만) */
    public boolean color = true;
    /** 미리보기 방식 (저장 안 함): 0 = 흑백 망점(레이저), 1 = 회색조, 2 = 컬러 */
    public int previewMode = 0;
    public String range = "";

    public int physW() { return PHYS_W[paper]; }
    public int physH() { return PHYS_H[paper]; }
    /** 인쇄 가능 영역 = 래스터 비트맵 크기 */
    public int printW() { return PHYS_W[paper] - 2 * LEFT_OFFSET; }
    public int printH() { return PHYS_H[paper] - 2 * PclWriter.TOP_OFFSET; }
    public int paperCode() { return PAPER_CODE[paper]; }
    public int threshold() { return dark ? 215 : 175; }
    public float gamma() { return PclWriter.GAMMAS[bright]; }
    /** 양면 인쇄 중에는 항상 한 부씩(collate) */
    public boolean effectiveCollate() { return collate || duplex != 0; }

    public PrintOptions copy() {
        PrintOptions o = new PrintOptions();
        o.paper = paper; o.duplex = duplex; o.nup = nup; o.orientation = orientation; o.scale = scale;
        o.parity = parity; o.copies = copies; o.bright = bright; o.reverse = reverse; o.collate = collate;
        o.tonerSave = tonerSave; o.photo = photo; o.dark = dark; o.range = range;
        o.color = color; o.previewMode = previewMode;
        return o;
    }

    public void load(SharedPreferences p) {
        paper = clamp(p.getInt("paper", 0), 0, PAPER_NAMES.length - 1);
        duplex = clamp(p.getInt("duplexMode", 0), 0, 2);
        nup = p.getInt("nup", 1);
        if (nup != 1 && nup != 2 && nup != 4) nup = 1;
        orientation = clamp(p.getInt("orientation", 0), 0, 2);
        scale = clamp(p.getInt("scale", 0), 0, 1);
        bright = clamp(p.getInt("bright", PclWriter.DEFAULT_LEVEL), 0, PclWriter.GAMMAS.length - 1);
        reverse = p.getBoolean("reverse", false);
        collate = p.getBoolean("collate", true);
        tonerSave = p.getBoolean("tonerSave", false);
        photo = p.getBoolean("photo", false);
        dark = p.getBoolean("dark", false);
        color = p.getBoolean("color", true);
        // 부수·페이지 범위·홀짝은 문서마다 다르므로 저장하지 않음
    }

    public void save(SharedPreferences p) {
        p.edit().putInt("paper", paper).putInt("duplexMode", duplex).putInt("nup", nup)
                .putInt("orientation", orientation).putInt("scale", scale).putInt("bright", bright)
                .putBoolean("reverse", reverse).putBoolean("collate", collate).putBoolean("tonerSave", tonerSave)
                .putBoolean("photo", photo).putBoolean("dark", dark).putBoolean("color", color).apply();
    }

    public void resetAdvanced() {
        nup = 1; orientation = 0; scale = 0; parity = 0; bright = PclWriter.DEFAULT_LEVEL;
        reverse = false; collate = true; tonerSave = false; photo = false; dark = false; color = true;
    }

    /** 미리보기 결과에 영향을 주는 값들 */
    public String previewKey() {
        return paper + "|" + nup + "|" + orientation + "|" + scale + "|" + parity + "|" + bright + "|"
                + reverse + "|" + tonerSave + "|" + photo + "|" + dark + "|" + range + "|" + color + "|" + previewMode;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
