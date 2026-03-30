package com.connectionpoolexhaustion.chaos;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/chaos")
@RequiredArgsConstructor
public class ChaosController {

    private final ChaosService chaosService;

    @PostMapping("/inject/{type}")
    public ResponseEntity<ChaosState> inject(
            @PathVariable String type,
            @RequestBody(required = false) Map<String, Object> params) {
        if (params == null) params = Map.of();

        try {
            ChaosType chaosType = ChaosType.fromKey(type);
            ChaosState state = switch (chaosType) {
                case SLOW_QUERY -> chaosService.injectSlowQuery(
                        intParam(params, "delaySeconds", 10),
                        intParam(params, "threadCount", 5));
                case LONG_TX -> chaosService.injectLongTx(
                        intParam(params, "delayMs", 2000));
                case LEAK -> chaosService.injectLeak(
                        intParam(params, "count", 3));
                case NESTED_DEADLOCK -> chaosService.injectNestedDeadlock();
                case OSIV -> ChaosState.active("osiv", Map.of());
            };
            return ResponseEntity.ok(state);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @DeleteMapping("/clear/{type}")
    public ResponseEntity<ChaosState> clear(@PathVariable String type) {
        try {
            ChaosType chaosType = ChaosType.fromKey(type);
            ChaosState state = switch (chaosType) {
                case SLOW_QUERY -> chaosService.clearSlowQuery();
                case LONG_TX -> chaosService.clearLongTx();
                case LEAK -> chaosService.clearLeak();
                case NESTED_DEADLOCK -> chaosService.clearNestedDeadlock();
                case OSIV -> ChaosState.inactive("osiv");
            };
            return ResponseEntity.ok(state);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, ChaosState>> status() {
        return ResponseEntity.ok(chaosService.getStatus());
    }

    @PostMapping("/reset")
    public ResponseEntity<Map<String, ChaosState>> reset() {
        chaosService.resetAll();
        return ResponseEntity.ok(chaosService.getStatus());
    }

    private int intParam(Map<String, Object> params, String key, int defaultValue) {
        Object val = params.get(key);
        if (val == null) return defaultValue;
        if (val instanceof Number) return ((Number) val).intValue();
        return Integer.parseInt(val.toString());
    }
}
