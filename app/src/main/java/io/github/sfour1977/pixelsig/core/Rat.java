package io.github.sfour1977.pixelsig.core;

/** 状态栏制式标。NONE = 不画。 */
public enum Rat {
    NONE(""),
    G2("2G"),
    G3("3G"),
    G4("4G"),
    G5("5G"),
    G5A("5A");

    public final String label;

    Rat(String label) {
        this.label = label;
    }

    /**
     * 把底层 networkType 和 TelephonyDisplayInfo 的 override 合成一个制式。
     * NSA 组网时底层报 LTE，必须看 override 才能显示 5G；5G-A 看 NR_ADVANCED。
     */
    public static Rat from(int networkType, int overrideType) {
        // TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_*（数值固定，避免版本差异）
        // 1=LTE_CA 2=LTE_ADVANCED_PRO 3=NR_NSA 4=NR_NSA_MMWAVE 5=NR_ADVANCED
        if (overrideType == 5) {
            return G5A;
        }
        if (overrideType == 3 || overrideType == 4) {
            return G5;
        }
        switch (networkType) {
            case 20: // NR
                return G5;
            case 13: // LTE
            case 19: // LTE_CA
                return G4;
            case 3:  // UMTS
            case 5:  // EVDO_0
            case 6:  // EVDO_A
            case 8:  // HSDPA
            case 9:  // HSUPA
            case 10: // HSPA
            case 12: // EVDO_B
            case 14: // EHRPD
            case 15: // HSPAP
            case 17: // TD_SCDMA
                return G3;
            case 1:  // GPRS
            case 2:  // EDGE
            case 4:  // CDMA
            case 7:  // 1xRTT
            case 11: // IDEN
            case 16: // GSM
                return G2;
            default:
                return NONE;
        }
    }
}
