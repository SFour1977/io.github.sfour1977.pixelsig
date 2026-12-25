package io.github.sfour1977.pixelsig.core;

/** 一次绘制需要的全部信息，不可变。 */
public final class IconState {

    public static final IconState EMPTY =
            new IconState(false, 0, 0, Rat.NONE, false, false, false, true, false, false);

    /** 是否双卡（有两张可用卡）。false 时按“单卡满高”绘制。 */
    public final boolean dual;
    /** 正在上网那张卡（默认数据卡）的信号格数 0..4。 */
    public final int primaryLevel;
    /** 另一张卡的信号格数 0..4，双卡时画成四颗小点。 */
    public final int secondaryLevel;
    /** 上网卡的制式。 */
    public final Rat rat;
    /** WiFi 已连接。 */
    public final boolean wifi;
    /** 上行（发送）数据活动。 */
    public final boolean tx;
    /** 下行（接收）数据活动。 */
    public final boolean rx;
    /** 移动数据开关是否打开（关掉时不画制式标）。 */
    public final boolean dataEnabled;
    /** 上网卡是否漫游。 */
    public final boolean primaryRoaming;
    /** 另一张卡是否漫游。 */
    public final boolean secondaryRoaming;

    public IconState(boolean dual, int primaryLevel, int secondaryLevel,
                     Rat rat, boolean wifi, boolean tx, boolean rx) {
        this(dual, primaryLevel, secondaryLevel, rat, wifi, tx, rx, true, false, false);
    }

    public IconState(boolean dual, int primaryLevel, int secondaryLevel,
                     Rat rat, boolean wifi, boolean tx, boolean rx,
                     boolean dataEnabled) {
        this(dual, primaryLevel, secondaryLevel, rat, wifi, tx, rx, dataEnabled, false, false);
    }

    public IconState(boolean dual, int primaryLevel, int secondaryLevel,
                     Rat rat, boolean wifi, boolean tx, boolean rx,
                     boolean dataEnabled, boolean primaryRoaming, boolean secondaryRoaming) {
        this.dual = dual;
        this.primaryLevel = clamp(primaryLevel);
        this.secondaryLevel = clamp(secondaryLevel);
        this.rat = rat == null ? Rat.NONE : rat;
        this.wifi = wifi;
        this.tx = tx;
        this.rx = rx;
        this.dataEnabled = dataEnabled;
        this.primaryRoaming = primaryRoaming;
        this.secondaryRoaming = secondaryRoaming;
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 4 ? 4 : v);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof IconState)) {
            return false;
        }
        IconState s = (IconState) o;
        return dual == s.dual
                && primaryLevel == s.primaryLevel
                && secondaryLevel == s.secondaryLevel
                && rat == s.rat
                && wifi == s.wifi
                && tx == s.tx
                && rx == s.rx
                && dataEnabled == s.dataEnabled
                && primaryRoaming == s.primaryRoaming
                && secondaryRoaming == s.secondaryRoaming;
    }

    @Override
    public int hashCode() {
        int h = dual ? 1 : 0;
        h = h * 31 + primaryLevel;
        h = h * 31 + secondaryLevel;
        h = h * 31 + rat.ordinal();
        h = h * 31 + (wifi ? 1 : 0);
        h = h * 31 + (tx ? 1 : 0);
        h = h * 31 + (rx ? 1 : 0);
        h = h * 31 + (dataEnabled ? 1 : 0);
        h = h * 31 + (primaryRoaming ? 1 : 0);
        h = h * 31 + (secondaryRoaming ? 1 : 0);
        return h;
    }

    @Override
    public String toString() {
        return "IconState{dual=" + dual + ", p=" + primaryLevel + ", s=" + secondaryLevel
                + ", rat=" + rat + ", wifi=" + wifi + ", tx=" + tx + ", rx=" + rx
                + ", roam=" + primaryRoaming + "/" + secondaryRoaming + '}';
    }
}
