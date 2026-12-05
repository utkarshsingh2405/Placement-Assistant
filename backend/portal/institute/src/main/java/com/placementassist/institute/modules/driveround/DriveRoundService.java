package com.placementassist.institute.modules.driveround;

import com.placementassist.institute.common.enums.RoundResultStatus;
import com.placementassist.institute.modules.companydrive.Drive;
import com.placementassist.institute.modules.companydrive.DriveRepository;
import com.placementassist.institute.modules.driveround.dto.*;
import com.placementassist.institute.modules.student.Student;
import com.placementassist.institute.modules.student.StudentRepository;
import com.placementassist.shared.exception.ApiException;
import com.placementassist.shared.exception.NotFoundException;
import com.placementassist.shared.util.CsvUtil;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Service managing evaluation rounds in recruitment drives, candidate evaluations, and funnel statistics.
 */
@Service
public class DriveRoundService {

    private final DriveRoundRepository driveRoundRepository;
    private final RoundResultRepository roundResultRepository;
    private final DriveRepository driveRepository;
    private final StudentRepository studentRepository;
    private final DriveRoundMapper mapper;

    public DriveRoundService(
            DriveRoundRepository driveRoundRepository,
            RoundResultRepository roundResultRepository,
            DriveRepository driveRepository,
            StudentRepository studentRepository,
            DriveRoundMapper mapper) {
        this.driveRoundRepository = driveRoundRepository;
        this.roundResultRepository = roundResultRepository;
        this.driveRepository = driveRepository;
        this.studentRepository = studentRepository;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<DriveRoundResponse> getAllRounds(Long driveId, Boolean activeOnly, String search) {
        List<DriveRound> rounds = driveId != null
                ? driveRoundRepository.findByDriveIdOrderByOrderNoAsc(driveId)
                : driveRoundRepository.findAllWithDriveAndCompanyOrderByDriveAndOrder();

        String q = search != null ? search.trim().toLowerCase() : "";
        List<DriveRound> filtered = rounds.stream()
                .filter(r -> {
                    if (Boolean.TRUE.equals(activeOnly) && r.getDrive() != null && r.getDrive().getStatus() != null) {
                        String ds = r.getDrive().getStatus().name();
                        if (!"ACTIVE".equals(ds) && !"UPCOMING".equals(ds)) {
                            return false;
                        }
                    }
                    if (!q.isEmpty()) {
                        String title = r.getDrive() != null && r.getDrive().getTitle() != null ? r.getDrive().getTitle().toLowerCase() : "";
                        String comp = (r.getDrive() != null && r.getDrive().getCompany() != null && r.getDrive().getCompany().getName() != null)
                                ? r.getDrive().getCompany().getName().toLowerCase() : "";
                        String rt = r.getRoundType() != null ? r.getRoundType().name().toLowerCase().replace('_', ' ') : "";
                        String ven = r.getVenue() != null ? r.getVenue().toLowerCase() : "";
                        return title.contains(q) || comp.contains(q) || rt.contains(q) || ven.contains(q);
                    }
                    return true;
                })
                .toList();

        return enrichRoundResponses(filtered);
    }

    @Transactional(readOnly = true)
    public List<DriveRoundResponse> getRoundsForDrive(Long driveId) {
        if (!driveRepository.existsById(driveId)) {
            throw new NotFoundException("Drive", driveId);
        }
        return enrichRoundResponses(driveRoundRepository.findByDriveIdOrderByOrderNoAsc(driveId));
    }

    @Transactional(readOnly = true)
    public DriveRoundResponse getRound(Long roundId) {
        DriveRound round = driveRoundRepository.findById(roundId)
                .orElseThrow(() -> new NotFoundException("DriveRound", roundId));
        return enrichRoundResponses(List.of(round)).get(0);
    }

    private List<DriveRoundResponse> enrichRoundResponses(List<DriveRound> rounds) {
        if (rounds.isEmpty()) return List.of();

        List<Long> ids = rounds.stream().map(DriveRound::getId).toList();
        java.util.Map<Long, long[]> statsMap = new java.util.HashMap<>();
        for (Object[] row : roundResultRepository.countResultStatsByRoundIds(ids)) {
            Long rid = ((Number) row[0]).longValue();
            RoundResultStatus st = (RoundResultStatus) row[1];
            long cnt = ((Number) row[2]).longValue();
            long[] arr = statsMap.computeIfAbsent(rid, k -> new long[3]); // [passed, failed, pending]
            if (st == RoundResultStatus.PASSED || st == RoundResultStatus.QUALIFIED) {
                arr[0] += cnt;
            } else if (st == RoundResultStatus.FAILED || st == RoundResultStatus.ABSENT) {
                arr[1] += cnt;
            } else {
                arr[2] += cnt;
            }
        }

        List<DriveRoundResponse> out = new ArrayList<>(rounds.size());
        for (DriveRound r : rounds) {
            DriveRoundResponse dto = mapper.toRoundResponse(r);
            if (r.getDrive() != null) {
                if (r.getDrive().getCompany() != null) {
                    dto.setCompanyName(r.getDrive().getCompany().getName());
                }
                if (r.getDrive().getStatus() != null) {
                    dto.setDriveStatus(r.getDrive().getStatus().name());
                }
            }
            long[] st = statsMap.getOrDefault(r.getId(), new long[3]);
            long total = st[0] + st[1] + st[2];
            dto.setPassedCount(st[0]);
            dto.setFailedCount(st[1]);
            dto.setPendingCount(st[2]);
            dto.setTotalEvaluated(total);
            if ("COMPLETED".equals(dto.getDriveStatus()) || (total > 0 && st[2] == 0 && (st[0] > 0 || st[1] > 0))) {
                dto.setStatus("COMPLETED");
            } else if (total > 0) {
                dto.setStatus("IN_PROGRESS");
            } else {
                dto.setStatus("SCHEDULED");
            }
            out.add(dto);
        }
        return out;
    }

    @Transactional
    public DriveRoundResponse createRound(Long driveId, CreateRoundRequest request) {
        Drive drive = driveRepository.findById(driveId)
                .orElseThrow(() -> new NotFoundException("Drive", driveId));

        DriveRound round = mapper.toRoundEntity(request);
        round.setDrive(drive);

        round = driveRoundRepository.save(round);
        return mapper.toRoundResponse(round);
    }

    @Transactional
    public DriveRoundResponse updateRound(Long roundId, UpdateRoundRequest request) {
        DriveRound round = driveRoundRepository.findById(roundId)
                .orElseThrow(() -> new NotFoundException("DriveRound", roundId));

        mapper.updateRoundFromDto(request, round);
        round = driveRoundRepository.save(round);
        return mapper.toRoundResponse(round);
    }

    @Transactional
    public void deleteRound(Long roundId) {
        DriveRound round = driveRoundRepository.findById(roundId)
                .orElseThrow(() -> new NotFoundException("DriveRound", roundId));
        driveRoundRepository.delete(round);
    }

    // --- ROUND RESULTS ---

    @Transactional(readOnly = true)
    public List<RoundResultResponse> getResultsForRound(Long roundId) {
        if (!driveRoundRepository.existsById(roundId)) {
            throw new NotFoundException("DriveRound", roundId);
        }
        return roundResultRepository.findByRoundId(roundId).stream()
                .map(mapper::toResultResponse)
                .toList();
    }

    @Transactional
    public RoundResultResponse submitResult(Long roundId, SubmitRoundResultRequest request) {
        DriveRound round = driveRoundRepository.findById(roundId)
                .orElseThrow(() -> new NotFoundException("DriveRound", roundId));

        Student student = studentRepository.findById(request.getStudentId())
                .orElseThrow(() -> new NotFoundException("Student", request.getStudentId()));

        RoundResult result = roundResultRepository.findByRoundIdAndStudentId(roundId, student.getId())
                .orElseGet(() -> RoundResult.builder()
                        .round(round)
                        .student(student)
                        .build());

        result.setScore(request.getScore());
        result.setResult(request.getResult());
        result.setRemarks(request.getRemarks());

        result = roundResultRepository.save(result);
        return mapper.toResultResponse(result);
    }

    /**
     * Bulk uploads candidate round scores and outcomes from a CSV spreadsheet.
     * CSV columns expected: RollNo, Score, Result, Remarks
     */
    @Transactional
    public int bulkUploadResultsCsv(Long roundId, MultipartFile file) {
        DriveRound round = driveRoundRepository.findById(roundId)
                .orElseThrow(() -> new NotFoundException("DriveRound", roundId));

        if (file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "Uploaded CSV file is empty");
        }

        try (InputStream is = file.getInputStream()) {
            List<String[]> rows = CsvUtil.readCsv(is);
            if (rows.isEmpty()) {
                return 0;
            }

            int processedCount = 0;
            // Check for header row
            int startIdx = 0;
            if (rows.get(0).length > 0 && rows.get(0)[0].toLowerCase().contains("roll")) {
                startIdx = 1;
            }

            for (int i = startIdx; i < rows.size(); i++) {
                String[] row = rows.get(i);
                if (row.length < 3) continue;

                String rollNo = row[0].trim();
                Optional<Student> studentOpt = studentRepository.findByRollNo(rollNo);
                if (studentOpt.isEmpty()) continue;

                Student student = studentOpt.get();
                Double score = null;
                try {
                    score = Double.parseDouble(row[1].trim());
                } catch (Exception ignored) {}

                RoundResultStatus status = RoundResultStatus.PENDING;
                try {
                    status = RoundResultStatus.valueOf(row[2].trim().toUpperCase());
                } catch (Exception ignored) {}

                String remarks = row.length > 3 ? row[3].trim() : null;

                RoundResult result = roundResultRepository.findByRoundIdAndStudentId(roundId, student.getId())
                        .orElseGet(() -> RoundResult.builder()
                                .round(round)
                                .student(student)
                                .build());

                result.setScore(score);
                result.setResult(status);
                result.setRemarks(remarks);

                roundResultRepository.save(result);
                processedCount++;
            }

            return processedCount;
        } catch (Exception e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CSV_PROCESSING_FAILED", "Failed to process results CSV: " + e.getMessage());
        }
    }

    /**
     * Calculates candidate progression funnel across all ordered rounds of a drive.
     */
    @Transactional(readOnly = true)
    public DriveFunnelResponse getDriveFunnel(Long driveId) {
        Drive drive = driveRepository.findById(driveId)
                .orElseThrow(() -> new NotFoundException("Drive", driveId));

        List<DriveRound> rounds = driveRoundRepository.findByDriveIdOrderByOrderNoAsc(driveId);
        List<DriveFunnelResponse.FunnelStage> stages = new ArrayList<>();

        for (DriveRound r : rounds) {
            long passed = roundResultRepository.countByRoundIdAndResult(r.getId(), RoundResultStatus.PASSED)
                    + roundResultRepository.countByRoundIdAndResult(r.getId(), RoundResultStatus.QUALIFIED);
            stages.add(DriveFunnelResponse.FunnelStage.builder()
                    .orderNo(r.getOrderNo())
                    .roundType(r.getRoundType())
                    .passedCount(passed)
                    .build());
        }

        return DriveFunnelResponse.builder()
                .driveId(drive.getId())
                .driveTitle(drive.getTitle())
                .totalEligibleStudents(studentRepository.count())
                .funnel(stages)
                .build();
    }
}
