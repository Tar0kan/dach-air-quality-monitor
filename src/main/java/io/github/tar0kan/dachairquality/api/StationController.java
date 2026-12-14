package io.github.tar0kan.dachairquality.api;

import io.github.tar0kan.dachairquality.api.dto.StationSummaryDto;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
public class StationController {

    private final StationQueryService stationQueryService;

    public StationController(StationQueryService stationQueryService) {
        this.stationQueryService = stationQueryService;
    }

    /**
     * Stations with their latest reading per pollutant - what the map renders.
     * Example: GET /api/stations?country=DE
     */
    @GetMapping("/api/stations")
    public List<StationSummaryDto> getStations(@RequestParam(required = false) String country) {
        return stationQueryService.findStationSummaries(country);
    }
}
