package io.github.tar0kan.dachairquality.api;

import io.github.tar0kan.dachairquality.api.dto.LatestReadingDto;
import io.github.tar0kan.dachairquality.api.dto.StationSummaryDto;
import io.github.tar0kan.dachairquality.domain.Station;
import io.github.tar0kan.dachairquality.repository.LatestReadingProjection;
import io.github.tar0kan.dachairquality.repository.ReadingRepository;
import io.github.tar0kan.dachairquality.repository.StationRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class StationQueryService {

    private final StationRepository stationRepository;
    private final ReadingRepository readingRepository;

    public StationQueryService(StationRepository stationRepository, ReadingRepository readingRepository) {
        this.stationRepository = stationRepository;
        this.readingRepository = readingRepository;
    }

    public List<StationSummaryDto> findStationSummaries(String countryCode) {
        List<Station> stations = countryCode == null
                ? stationRepository.findAll()
                : stationRepository.findByCountryCode(countryCode.toUpperCase());

        if (stations.isEmpty()) {
            return List.of();
        }

        List<Long> stationIds = stations.stream().map(Station::getId).toList();
        List<LatestReadingProjection> latestReadings =
                readingRepository.findLatestReadingPerSensorForStations(stationIds);

        Map<Long, List<LatestReadingProjection>> readingsByStationId = latestReadings.stream()
                .collect(Collectors.groupingBy(LatestReadingProjection::getStationId));

        return stations.stream()
                .map(station -> toSummary(station, readingsByStationId.getOrDefault(station.getId(), List.of())))
                .toList();
    }

    private StationSummaryDto toSummary(Station station, List<LatestReadingProjection> readings) {
        List<LatestReadingDto> latest = readings.stream()
                .map(r -> new LatestReadingDto(
                        r.getParameterName(),
                        r.getParameterUnits(),
                        r.getValue(),
                        r.getMeasuredTo()))
                .toList();

        return new StationSummaryDto(
                station.getId(),
                station.getName(),
                station.getCountryCode(),
                station.getLatitude(),
                station.getLongitude(),
                station.getProviderName(),
                station.isLowCostSensor(),
                latest);
    }
}
