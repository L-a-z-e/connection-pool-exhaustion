package com.connectionpoolexhaustion.chaos;

public enum ChaosType {
    SLOW_QUERY("slow-query"),
    LONG_TX("long-tx"),
    LEAK("leak"),
    NESTED_DEADLOCK("nested-deadlock"),
    OSIV("osiv");

    private final String key;

    ChaosType(String key) {
        this.key = key;
    }

    public String getKey() {
        return key;
    }

    public static ChaosType fromKey(String key) {
        for (ChaosType type : values()) {
            if (type.key.equals(key)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown chaos type: " + key);
    }
}
