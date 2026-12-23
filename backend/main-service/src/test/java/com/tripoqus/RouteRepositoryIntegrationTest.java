package com.tripoqus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Itinerary;
import com.tripoqus.entity.ItineraryDay;
import com.tripoqus.entity.ItineraryStop;
import com.tripoqus.entity.Place;
import com.tripoqus.entity.RouteGenerationJob;
import com.tripoqus.entity.TempRouteCandidate;
import com.tripoqus.entity.User;
import com.tripoqus.entity.Vote;
import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStatus;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;
import com.tripoqus.repository.ItineraryDayRepository;
import com.tripoqus.repository.ItineraryRepository;
import com.tripoqus.repository.ItineraryStopRepository;
import com.tripoqus.repository.PlaceRepository;
import com.tripoqus.repository.RouteGenerationJobRepository;
import com.tripoqus.repository.TempRouteCandidateRepository;
import com.tripoqus.service.GroupService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class RouteRepositoryIntegrationTest {

    private static final GeometryFactory GEOMETRY = new GeometryFactory(new PrecisionModel(), 4326);
    private static final List<RouteGenerationJobStatus> ACTIVE_JOBS = List.of(
            RouteGenerationJobStatus.PENDING, RouteGenerationJobStatus.PROCESSING);

    @PersistenceContext
    private EntityManager em;
    @Autowired
    private GroupService groupService;
    @Autowired
    private PlaceRepository places;
    @Autowired
    private TempRouteCandidateRepository candidates;
    @Autowired
    private RouteGenerationJobRepository jobs;
    @Autowired
    private ItineraryRepository itineraries;
    @Autowired
    private ItineraryDayRepository days;
    @Autowired
    private ItineraryStopRepository stops;

    @Test
    void placeShouldRoundTripGeographyAndJson() {
        Place place = createPlace();
        String osmId = place.getOsmId();
        UUID id = place.getId();
        em.clear();

        Place loaded = places.findByOsmId(osmId).orElseThrow();
        assertEquals(id, loaded.getId());
        assertEquals(4326, loaded.getLocation().getSRID());
        assertEquals(30.7056, loaded.getLocation().getX(), 0.000001);
        assertEquals(36.8841, loaded.getLocation().getY(), 0.000001);
        assertEquals("museum", loaded.getOsmTags().get("tourism"));
        assertEquals(0, new BigDecimal("100.00").compareTo(loaded.getEstimatedCost()));
        assertTrue(places.findByOsmId("missing-" + UUID.randomUUID()).isEmpty());
    }

    @Test
    void candidatesShouldBeScopedToGroup() {
        Group a = createGroup();
        Group b = createGroup();
        Place place = createPlace();
        TempRouteCandidate candidateA = candidates.saveAndFlush(candidate(a, place));
        TempRouteCandidate other = candidate(b, place);
        other.setEstimatedCostPerPerson(new BigDecimal("200.00"));
        candidates.saveAndFlush(other);
        UUID groupA = a.getId(), groupB = b.getId(), placeId = place.getId();
        UUID candidateId = candidateA.getId();
        em.clear();

        assertEquals(1, candidates.findAllByGroup_Id(groupA).size());
        assertEquals(candidateId, candidates.findByGroup_IdAndPlace_Id(groupA, placeId)
                .orElseThrow().getId());
        assertEquals(0, new BigDecimal("200.00").compareTo(candidates
                .findByGroup_IdAndPlace_Id(groupB, placeId).orElseThrow().getEstimatedCostPerPerson()));
        assertTrue(candidates.findByGroup_IdAndPlace_Id(groupA, UUID.randomUUID()).isEmpty());
    }

    @Test
    void duplicateCandidateShouldBeRejectedByDatabase() {
        Group group = createGroup();
        Place place = createPlace();
        candidates.saveAndFlush(candidate(group, place));
        assertConstraint("uk_temp_route_candidates_group_place",
                () -> candidates.saveAndFlush(candidate(group, place)));
    }

    @Test
    void jobQueryShouldRespectGroupAndTerminalStatus() {
        Group a = createGroup();
        Group b = createGroup();
        RouteGenerationJob job = jobs.saveAndFlush(job(a));
        UUID id = job.getId(), groupId = a.getId(), otherId = b.getId();
        em.clear();
        assertTrue(jobs.existsByGroup_IdAndStatusIn(groupId, ACTIVE_JOBS));
        assertFalse(jobs.existsByGroup_IdAndStatusIn(otherId, ACTIVE_JOBS));
        assertTrue(jobs.findByIdAndGroup_Id(id, otherId).isEmpty());
        RouteGenerationJob loaded = jobs.findByIdAndGroup_Id(id, groupId).orElseThrow();
        loaded.setStatus(RouteGenerationJobStatus.FAILED);
        loaded.setStartedAt(OffsetDateTime.now());
        loaded.setCompletedAt(OffsetDateTime.now());
        loaded.setErrorMessage("test failure");
        jobs.saveAndFlush(loaded);
        em.clear();
        assertFalse(jobs.existsByGroup_IdAndStatusIn(groupId, ACTIVE_JOBS));
        Group reloaded = em.find(Group.class, groupId);
        assertNotNull(jobs.saveAndFlush(job(reloaded)).getId());
    }

    @Test
    void secondActiveJobShouldBeRejectedByDatabase() {
        Group group = createGroup();
        RouteGenerationJob processing = job(group);
        processing.setStatus(RouteGenerationJobStatus.PROCESSING);
        processing.setStartedAt(OffsetDateTime.now());
        jobs.saveAndFlush(processing);
        assertConstraint("idx_one_active_route_job_per_group",
                () -> jobs.saveAndFlush(job(group)));
    }

    @Test
    void secondActiveItineraryShouldBeRejectedByDatabase() {
        Group group = createGroup();
        itineraries.saveAndFlush(itinerary(group, 1));
        assertConstraint("idx_one_active_itinerary_per_group",
                () -> itineraries.saveAndFlush(itinerary(group, 2)));
    }

    @Test
    void supersededRouteShouldRemainQueryableAndDeletedRouteShouldBeExcluded() {
        Group group = createGroup();
        Itinerary old = itineraries.saveAndFlush(itinerary(group, 1));
        old.setStatus(ItineraryStatus.SUPERSEDED);
        itineraries.saveAndFlush(old); // flush before inserting new ACTIVE
        Itinerary next = itineraries.saveAndFlush(itinerary(group, 2));
        UUID groupId = group.getId(), oldId = old.getId(), nextId = next.getId();
        em.clear();
        Itinerary historic = itineraries.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 1)
                .orElseThrow();
        assertEquals(oldId, historic.getId());
        assertEquals(ItineraryStatus.SUPERSEDED, historic.getStatus());
        Itinerary current = itineraries.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 2)
                .orElseThrow();
        assertEquals(nextId, current.getId());
        assertEquals(ItineraryStatus.ACTIVE, current.getStatus());
        assertArrayEquals(new Integer[] { 1, 2 }, current.getChangedDays());
        historic.setIsDeleted(true);
        historic.setDeletedAt(OffsetDateTime.now());
        itineraries.saveAndFlush(historic);
        em.clear();
        assertTrue(itineraries.findByGroup_IdAndRouteVersionAndIsDeletedFalse(groupId, 1).isEmpty());
    }

    @Test
    void daysAndStopsShouldBeReturnedInOrder() {
        Group group = createGroup();
        Itinerary itinerary = itineraries.saveAndFlush(itinerary(group, 1));
        ItineraryDay second = days.saveAndFlush(day(itinerary, 2));
        ItineraryDay first = day(itinerary, 1);
        first.setClusterCentroid(GEOMETRY.createPoint(new Coordinate(30.7056, 36.8841)));
        first.setRoutePolyline(GEOMETRY.createLineString(new Coordinate[] {
                new Coordinate(30.7133, 36.8969), new Coordinate(30.7056, 36.8841) }));
        first.setEncodedPolyline("test-encoded-polyline");
        first = days.saveAndFlush(first);
        Place place = createPlace();
        stops.saveAndFlush(stop(first, 3, ItineraryStopNodeType.END_ACCOMMODATION, null, 660, 660));
        stops.saveAndFlush(stop(first, 1, ItineraryStopNodeType.START_ACCOMMODATION, null, 540, 540));
        stops.saveAndFlush(stop(first, 2, ItineraryStopNodeType.ATTRACTION, place, 560, 620));
        UUID itineraryId = itinerary.getId(), firstId = first.getId(), secondId = second.getId();
        em.clear();
        assertEquals(List.of(1, 2), days.findAllByItinerary_IdOrderByDayNumberAsc(itineraryId)
                .stream().map(ItineraryDay::getDayNumber).toList());
        assertEquals(secondId, days.findByItinerary_IdAndDayNumber(itineraryId, 2).orElseThrow().getId());
        assertTrue(days.findByItinerary_IdAndDayNumber(itineraryId, 3).isEmpty());
        ItineraryDay loadedDay = days.findByItinerary_IdAndDayNumber(itineraryId, 1).orElseThrow();
        assertEquals(4326, loadedDay.getRoutePolyline().getSRID());
        assertEquals(2, loadedDay.getRoutePolyline().getNumPoints());
        assertEquals("test-encoded-polyline", loadedDay.getEncodedPolyline());
        List<ItineraryStop> ordered = stops.findAllByItineraryDay_IdOrderByStopOrderAsc(firstId);
        assertEquals(List.of(1, 2, 3), ordered.stream().map(ItineraryStop::getStopOrder).toList());
        assertNull(ordered.get(0).getPlace());
        assertEquals(place.getId(), ordered.get(1).getPlace().getId());
        assertEquals(LocalTime.of(9, 20), ordered.get(1).getPlannedArrivalTime());
        assertTrue(stops.findAllByItineraryDay_IdOrderByStopOrderAsc(secondId).isEmpty());
    }

    @Test
    void approvedVoteJobShouldBeFoundBySourceVoteId() {
        Group group = createGroup();
        Itinerary itinerary = itineraries.saveAndFlush(itinerary(group, 1));
        group.setCurrentRouteVersion(1);
        em.flush();
        Place target = createPlace();
        Vote vote = new Vote();
        vote.setGroup(group);
        vote.setItinerary(itinerary);
        vote.setBaseRouteVersion(1);
        vote.setDayNumber(1);
        vote.setVoteType(VoteType.ADD_PLACE);
        vote.setTargetPlace(target);
        vote.setInitiatedBy(group.getCreatedBy());
        vote.setEligibleVoterIds(new UUID[] { group.getCreatedBy().getId() });
        vote.setTotalEligibleVoters(1);
        vote.setApproveCount(1);
        vote.setStatus(VoteStatus.APPROVED);
        vote.setExpiresAt(OffsetDateTime.now().plusMinutes(10));
        vote.setResolvedAt(OffsetDateTime.now());
        em.persist(vote);
        em.flush();
        RouteGenerationJob job = job(group);
        job.setTriggerReason("VOTE_APPROVED");
        job.setSourceVoteId(vote.getId());
        jobs.saveAndFlush(job);
        UUID voteId = vote.getId(), jobId = job.getId();
        em.clear();
        assertEquals(jobId, jobs.findBySourceVoteId(voteId).orElseThrow().getId());
        assertTrue(jobs.findBySourceVoteId(UUID.randomUUID()).isEmpty());

        RouteGenerationJob existingJob = jobs.findBySourceVoteId(voteId)
                .orElseThrow();

        existingJob.setStatus(RouteGenerationJobStatus.FAILED);
        existingJob.setStartedAt(OffsetDateTime.now());
        existingJob.setCompletedAt(OffsetDateTime.now());
        existingJob.setErrorMessage("Test failure");

        jobs.saveAndFlush(existingJob);

        RouteGenerationJob duplicateJob = job(existingJob.getGroup());

        duplicateJob.setSourceVoteId(voteId);
        duplicateJob.setTriggerReason("VOTE_APPROVED");

        assertConstraint(
                "uk_route_job_source_vote",
                () -> jobs.saveAndFlush(duplicateJob));
    }

    private Group createGroup() {
        User user = new User();
        user.setEmail("route-test-" + UUID.randomUUID() + "@example.com");
        user.setFullName("Route Repository Test");
        user.setPasswordHash("hashed-password");
        em.persist(user);
        em.flush();
        LocalDate start = LocalDate.now().plusDays(10);
        UUID id = groupService.createGroup(user.getId(), new CreateGroupRequest(
                "Route Test", null, "Antalya", 36.8969, 30.7133,
                "Test Hotel", 36.8969, 30.7133, start, start.plusDays(1),
                LocalTime.of(9, 0), LocalTime.of(20, 0), "Europe/Istanbul", Currency.TRY, 15)).id();
        em.flush();
        return em.find(Group.class, id);
    }

    private Place createPlace() {
        Place place = new Place();
        place.setOsmId("test-" + UUID.randomUUID());
        place.setName("Test Museum");
        place.setCategory("museum");
        place.setOsmTags(Map.of("tourism", "museum"));
        place.setLocation(GEOMETRY.createPoint(new Coordinate(30.7056, 36.8841)));
        place.setEstimatedCost(new BigDecimal("100.00"));
        place.setCurrency(Currency.TRY);
        return places.saveAndFlush(place);
    }

    private TempRouteCandidate candidate(Group group, Place place) {
        TempRouteCandidate c = new TempRouteCandidate();
        c.setGroup(group);
        c.setPlace(place);
        c.setRecommendedVisitDurationMin(60);
        c.setHoursConfidence(HoursConfidence.SOURCE_PROVIDED);
        c.setEstimatedCostPerPerson(new BigDecimal("100.00"));
        return c;
    }

    private RouteGenerationJob job(Group group) {
        RouteGenerationJob job = new RouteGenerationJob();
        job.setGroup(group);
        job.setTriggeredBy(group.getCreatedBy());
        return job;
    }

    private Itinerary itinerary(Group group, int version) {
        Itinerary i = new Itinerary();
        i.setGroup(group);
        i.setRouteVersion(version);
        i.setChangedDays(new Integer[] { 1, 2 });
        return i;
    }

    private ItineraryDay day(Itinerary itinerary, int number) {
        ItineraryDay d = new ItineraryDay();
        d.setItinerary(itinerary);
        d.setDayNumber(number);
        d.setPlanDate(itinerary.getGroup().getStartDate().plusDays(number - 1));
        return d;
    }

    private ItineraryStop stop(ItineraryDay day, int order, ItineraryStopNodeType type,
            Place place, int arrival, int departure) {
        ItineraryStop s = new ItineraryStop();
        s.setItineraryDay(day);
        s.setStopOrder(order);
        s.setNodeType(type);
        s.setPlace(place);
        s.setPlannedArrivalTime(LocalTime.ofSecondOfDay(arrival * 60L));
        s.setPlannedDepartureTime(LocalTime.ofSecondOfDay(departure * 60L));
        s.setVisitDurationMin(departure - arrival);
        return s;
    }

    private void assertConstraint(String name, Runnable write) {
        DataIntegrityViolationException error = assertThrows(DataIntegrityViolationException.class, write::run);
        assertTrue(error.getMostSpecificCause().getMessage().contains(name),
                () -> "Expected constraint " + name + ", got: " + error.getMostSpecificCause().getMessage());
        // PostgreSQL transaction is aborted after a constraint violation; no more
        // queries in this test.
    }

    @Test
    void jobShouldBeFoundForUpdate() {

        Group group = createGroup();

        RouteGenerationJob savedJob = jobs.saveAndFlush(job(group));

        UUID jobId = savedJob.getId();

        em.clear();

        RouteGenerationJob lockedJob = jobs.findByIdForUpdate(jobId)
                .orElseThrow();

        assertEquals(jobId, lockedJob.getId());

        assertEquals(
                RouteGenerationJobStatus.PENDING,
                lockedJob.getStatus());

        assertTrue(
                jobs.findByIdForUpdate(UUID.randomUUID())
                        .isEmpty());
    }

    @Test
    void pendingJobsShouldBeReturnedInCreationOrder() {

        Group firstGroup = createGroup();
        Group secondGroup = createGroup();

        RouteGenerationJob firstJob = job(firstGroup);
        firstJob.setCreatedAt(
                OffsetDateTime.parse("2000-01-01T09:00:00Z"));

        RouteGenerationJob secondJob = job(secondGroup);
        secondJob.setCreatedAt(
                OffsetDateTime.parse("2000-01-01T10:00:00Z"));

        jobs.saveAndFlush(secondJob);
        jobs.saveAndFlush(firstJob);

        em.clear();

        List<UUID> pendingIds = jobs.findTop10ByStatusOrderByCreatedAtAscIdAsc(
                RouteGenerationJobStatus.PENDING)
                .stream()
                .map(RouteGenerationJob::getId)
                .toList();

        assertTrue(pendingIds.size() <= 10);

        assertTrue(pendingIds.contains(firstJob.getId()));
        assertTrue(pendingIds.contains(secondJob.getId()));

        assertTrue(
                pendingIds.indexOf(firstJob.getId()) < pendingIds.indexOf(secondJob.getId()));
    }
}
