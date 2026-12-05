package com.placementassist.institute.modules.driveround;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DriveRoundRepository extends JpaRepository<DriveRound, Long> {

    @Query("SELECT r FROM DriveRound r JOIN FETCH r.drive d LEFT JOIN FETCH d.company c ORDER BY d.id ASC, r.orderNo ASC")
    List<DriveRound> findAllWithDriveAndCompanyOrderByDriveAndOrder();

    List<DriveRound> findByDriveIdOrderByOrderNoAsc(Long driveId);

    long countByDriveId(Long driveId);
}
