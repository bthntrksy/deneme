package com.tripoqus.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Point;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(
    name = "itinerary_days",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_itinerary_days_itinerary_day_number", columnNames = {"itinerary_id", "day_number"})
    }
)
public class ItineraryDay {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", updatable = false, nullable = false, columnDefinition = "UUID DEFAULT gen_random_uuid()")
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "itinerary_id", nullable = false)
    private Itinerary itinerary;

    @Column(name = "day_number", nullable = false, columnDefinition = "INT CHECK (day_number >= 1)")
    private Integer dayNumber;

    @Column(name = "plan_date", nullable = false)
    private LocalDate planDate;

    @Column(name = "cluster_centroid", nullable = true, columnDefinition = "geography(Point, 4326)")
    private Point clusterCentroid;

    @Column(name = "route_polyline", nullable = true, columnDefinition = "geography(LineString, 4326)")
    private LineString routePolyline;

    @Column(name = "encoded_polyline", columnDefinition = "TEXT", nullable = true)
    private String encodedPolyline;

    @Column(name = "total_distance_meters", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer totalDistanceMeters = 0;

    @Column(name = "total_travel_time_sec", nullable = false, columnDefinition = "INT DEFAULT 0")
    private Integer totalTravelTimeSec = 0;

    @Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "TIMESTAMPTZ DEFAULT NOW()")
    private OffsetDateTime createdAt;

    public ItineraryDay() {
    }

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = OffsetDateTime.now();
        }
        if (this.totalDistanceMeters == null) {
            this.totalDistanceMeters = 0;
        }
        if (this.totalTravelTimeSec == null) {
            this.totalTravelTimeSec = 0;
        }
    }

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public Itinerary getItinerary() {
        return itinerary;
    }

    public void setItinerary(Itinerary itinerary) {
        this.itinerary = itinerary;
    }

    public Integer getDayNumber() {
        return dayNumber;
    }

    public void setDayNumber(Integer dayNumber) {
        this.dayNumber = dayNumber;
    }

    public LocalDate getPlanDate() {
        return planDate;
    }

    public void setPlanDate(LocalDate planDate) {
        this.planDate = planDate;
    }

    public Point getClusterCentroid() {
        return clusterCentroid;
    }

    public void setClusterCentroid(Point clusterCentroid) {
        this.clusterCentroid = clusterCentroid;
    }

    public LineString getRoutePolyline() {
        return routePolyline;
    }

    public void setRoutePolyline(LineString routePolyline) {
        this.routePolyline = routePolyline;
    }

    public String getEncodedPolyline() {
        return encodedPolyline;
    }

    public void setEncodedPolyline(String encodedPolyline) {
        this.encodedPolyline = encodedPolyline;
    }

    public Integer getTotalDistanceMeters() {
        return totalDistanceMeters;
    }

    public void setTotalDistanceMeters(Integer totalDistanceMeters) {
        this.totalDistanceMeters = totalDistanceMeters;
    }

    public Integer getTotalTravelTimeSec() {
        return totalTravelTimeSec;
    }

    public void setTotalTravelTimeSec(Integer totalTravelTimeSec) {
        this.totalTravelTimeSec = totalTravelTimeSec;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }
}