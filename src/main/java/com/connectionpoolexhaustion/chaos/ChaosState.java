package com.connectionpoolexhaustion.chaos;

import lombok.Getter;

import java.util.Map;

@Getter
public class ChaosState {
    private final String type;
    private final boolean active;
    private final Map<String, Object> params;

    public ChaosState(String type, boolean active, Map<String, Object> params) {
        this.type = type;
        this.active = active;
        this.params = params;
    }

    public static ChaosState active(String type, Map<String, Object> params) {
        return new ChaosState(type, true, params);
    }

    public static ChaosState inactive(String type) {
        return new ChaosState(type, false, Map.of());
    }
}
