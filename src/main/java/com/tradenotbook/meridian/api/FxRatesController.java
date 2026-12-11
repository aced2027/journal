package com.tradenotbook.meridian.api;

import com.tradenotbook.meridian.svc.FxRatesService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Port of src/app/api/fx-rates/route.ts. */
@RestController
@RequestMapping("/api/fx-rates")
public class FxRatesController {

    private final FxRatesService fxRates;

    public FxRatesController(FxRatesService fxRates) {
        this.fxRates = fxRates;
    }

    @GetMapping
    public Map<String, Object> rates(@RequestParam(name = "fresh", required = false) String fresh) {
        return fxRates.rates("1".equals(fresh));
    }
}
