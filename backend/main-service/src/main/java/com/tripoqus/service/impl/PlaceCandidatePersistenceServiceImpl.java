package com.tripoqus.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.repository.PlaceRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.service.PlaceCandidatePersistenceService;

@Service
public class PlaceCandidatePersistenceServiceImpl
        implements PlaceCandidatePersistenceService {

    private static final BigDecimal MAX_STORED_COST =
            new BigDecimal("99999999.99");

    private final PlaceRepository placeRepository;

    private final TempRouteCandidateRepository
            candidateRepository;

    public PlaceCandidatePersistenceServiceImpl(
            PlaceRepository placeRepository,
            TempRouteCandidateRepository candidateRepository) {

        this.placeRepository = placeRepository;
        this.candidateRepository = candidateRepository;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Place> persistCandidates(
            Group group,
            DiscoveryResult discovery,
            RoutePlanningRequest request,
            RoutePlanningResult result) {

        Map<String, DiscoveryResult.DiscoveredPlace>
                discoveryById = discovery.places()
                .stream()
                .collect(Collectors.toMap(
                        DiscoveryResult.DiscoveredPlace::placeId,
                        Function.identity()
                ));

        Map<String, RoutePlanningRequest.PlaceNode>
                requestById = request.places()
                .stream()
                .collect(Collectors.toMap(
                        RoutePlanningRequest.PlaceNode::placeId,
                        Function.identity()
                ));

        if (!discoveryById.keySet()
                .equals(requestById.keySet())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Discovery and planning candidates do not match"
            );
        }

        Map<String, Integer> selectedDays =
                collectSelectedDays(result);

        Map<String, RoutePlanningResult.ExcludedPlace>
                excludedById = result.excludedPlaces()
                .stream()
                .collect(Collectors.toMap(
                        RoutePlanningResult.ExcludedPlace::placeId,
                        Function.identity()
                ));

        Map<UUID, TempRouteCandidate> existingCandidates =
                candidateRepository
                        .findAllByGroup_Id(group.getId())
                        .stream()
                        .collect(Collectors.toMap(
                                candidate ->
                                        candidate.getPlace().getId(),
                                Function.identity()
                        ));

        Map<String, Place> persistedPlaces =
                new HashMap<>();

        var sortedPlaces = request.places()
                .stream()
                .sorted(Comparator.comparing(
                        RoutePlanningRequest.PlaceNode::placeId
                ))
                .toList();

        for (var node : sortedPlaces) {

            var discoveredPlace =
                    discoveryById.get(node.placeId());

            if (discoveredPlace.currency()
                    != group.getBaseCurrency()) {

                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Candidate currency does not match group currency"
                );
            }

            validateCost(discoveredPlace.estimatedCost());
            validateCost(node.estimatedCost());

            Place place = findOrCreatePlace(discoveredPlace);

            persistedPlaces.put(node.placeId(), place);

            TempRouteCandidate candidate =
                    existingCandidates.remove(place.getId());

            if (candidate == null) {

                candidate = new TempRouteCandidate();

                candidate.setGroup(group);
                candidate.setPlace(place);
            }

            updateCandidate(
                    candidate,
                    discoveredPlace,
                    node,
                    selectedDays.get(node.placeId()),
                    excludedById.get(node.placeId())
            );

            candidateRepository.save(candidate);
        }

        candidateRepository.deleteAll(
                existingCandidates.values()
        );

        return Map.copyOf(persistedPlaces);
    }

    private Place findOrCreatePlace(
            DiscoveryResult.DiscoveredPlace discovered) {

        var existing = placeRepository.findByOsmId(
                discovered.placeId()
        );

        if (existing.isPresent()) {
            return existing.get();
        }

        placeRepository.insertIfAbsent(
                discovered.placeId(),
                discovered.name(),
                discovered.category(),
                discovered.lat(),
                discovered.lng(),
                toLocalTime(discovered.openMinute()),
                toLocalTime(discovered.closeMinute()),
                discovered.openingHoursRaw(),
                discovered.hoursConfidence().name(),
                discovered.visitDurationMinutes(),
                discovered.estimatedCost(),
                discovered.currency().name()
        );

        return placeRepository.findByOsmId(
                discovered.placeId()
        ).orElseThrow(() ->
                new IllegalStateException(
                        "Place could not be persisted"
                )
        );
    }

    private void updateCandidate(
            TempRouteCandidate candidate,
            DiscoveryResult.DiscoveredPlace discovered,
            RoutePlanningRequest.PlaceNode node,
            Integer selectedDay,
            RoutePlanningResult.ExcludedPlace exclusion) {

        BigDecimal score = BigDecimal
                .valueOf(discovered.matchScore())
                .multiply(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.CEILING);

        candidate.setAiPriorityScore(score);

        candidate.setNodeType(node.nodeType());

        candidate.setRecommendedVisitDurationMin(
                node.visitDurationMinutes()
        );

        candidate.setEstimatedCostPerPerson(
                node.estimatedCost()
        );

        candidate.setIdealTimeWindowStart(
                toLocalTime(node.openMinute())
        );

        candidate.setIdealTimeWindowEnd(
                toLocalTime(node.closeMinute())
        );

        candidate.setHoursConfidence(
                node.hoursConfidence()
        );

        candidate.setIsSelectedInRoute(
                selectedDay != null
        );

        if (selectedDay != null) {

            candidate.setKmeansClusterDay(selectedDay);
            candidate.setExclusionReason(null);

        } else if (exclusion != null) {

            candidate.setKmeansClusterDay(exclusion.day());

            candidate.setExclusionReason(
                    exclusion.reasonCode().name()
                            + ": "
                            + exclusion.reason()
            );

        } else {

            candidate.setKmeansClusterDay(null);

            candidate.setExclusionReason(
                    "NOT_SELECTED"
            );
        }
    }

    private Map<String, Integer> collectSelectedDays(
            RoutePlanningResult result) {

        Map<String, Integer> selectedDays =
                new HashMap<>();

        for (var day : result.days()) {

            for (var stop : day.stops()) {

                if (stop.nodeType()
                        == ItineraryStopNodeType.ATTRACTION
                        || stop.nodeType()
                        == ItineraryStopNodeType.MANDATORY_RESTAURANT) {

                    selectedDays.put(
                            stop.placeId(),
                            day.day()
                    );
                }
            }
        }

        return selectedDays;
    }

    private LocalTime toLocalTime(int minute) {

        if (minute == 1440) {
            return LocalTime.of(23, 59, 59);
        }

        return LocalTime.ofSecondOfDay(
                minute * 60L
        );
    }

    private void validateCost(BigDecimal cost) {

        if (cost == null
                || cost.signum() < 0
                || cost.compareTo(MAX_STORED_COST) > 0
                || cost.stripTrailingZeros().scale() > 2) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Candidate cost exceeds storage limits"
            );
        }
    }
}