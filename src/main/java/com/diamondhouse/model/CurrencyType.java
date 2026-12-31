package com.diamondhouse.model;

/**
 * DiamondHouse is a single-currency economy: physical diamonds and the virtual
 * diamond bank. Kept as an enum so persisted/audit records still name the unit.
 */
public enum CurrencyType {
    DIAMOND("Diamonds", "♦");

    private final String defaultName;
    private final String defaultSymbol;

    CurrencyType(String defaultName, String defaultSymbol) {
        this.defaultName = defaultName;
        this.defaultSymbol = defaultSymbol;
    }

    public String getDefaultName() {
        return defaultName;
    }

    public String getDefaultSymbol() {
        return defaultSymbol;
    }

    public static CurrencyType fromString(String str) {
        return DIAMOND;
    }

    /** Legacy Netherite/Vault tokens are no longer accepted by commands. */
    public static boolean isKnown(String str) {
        if (str == null) return false;
        String s = str.toUpperCase().trim();
        return s.equals("DIAMOND") || s.equals("DIAMONDS");
    }
}
