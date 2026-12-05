package com.placementassist.placement.modules.drive;

import com.placementassist.placement.integration.InstituteClient;
import com.placementassist.placement.integration.dto.DriveMasterDto;
import com.placementassist.placement.modules.company.Company;
import com.placementassist.placement.modules.company.CompanyRepository;
import com.placementassist.placement.modules.stage.PlacementStage;
import com.placementassist.placement.modules.stage.PlacementStageRepository;
import com.placementassist.shared.exception.NotFoundException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Service
public class PlacementDriveService {

    private final PlacementDriveRepository driveRepository;
    private final PlacementStageRepository stageRepository;
    private final CompanyRepository companyRepository;
    private final InstituteClient instituteClient;

    public PlacementDriveService(
            PlacementDriveRepository driveRepository,
            PlacementStageRepository stageRepository,
            CompanyRepository companyRepository,
            InstituteClient instituteClient) {
        this.driveRepository = driveRepository;
        this.stageRepository = stageRepository;
        this.companyRepository = companyRepository;
        this.instituteClient = instituteClient;
    }

    @Transactional(readOnly = true)
    public Page<PlacementDrive> searchDrives(String search, Pageable pageable) {
        if (search != null && !search.isBlank()) {
            return driveRepository.findByTitleContainingIgnoreCaseOrJobRolesContainingIgnoreCase(search.trim(), search.trim(), pageable);
        }
        return driveRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public List<PlacementDrive> getDrivesByStatus(String status) {
        return driveRepository.findByStatus(status.toUpperCase().trim());
    }

    @Transactional(readOnly = true)
    public List<PlacementDrive> getAllDrives() {
        return driveRepository.findAll();
    }

    @Transactional
    public PlacementDrive getDriveById(Long id) {
        Optional<PlacementDrive> existing = driveRepository.findById(id)
                .or(() -> driveRepository.findByInstituteDriveId(id));
        if (existing.isPresent()) {
            return existing.get();
        }
        Optional<DriveMasterDto> masterOpt = instituteClient.getDriveById(id);
        if (masterOpt.isPresent()) {
            return syncFromInstituteDrive(masterOpt.get());
        }
        throw new NotFoundException("Placement Drive", id);
    }

    private PlacementDrive syncFromInstituteDrive(DriveMasterDto master) {
        String compName = master.getCompanyName() != null && !master.getCompanyName().isBlank()
                ? master.getCompanyName() : "Campus Partner";
        Company company = companyRepository.findByNameIgnoreCase(compName)
                .orElseGet(() -> companyRepository.save(Company.builder()
                        .name(compName)
                        .website(master.getCompanyWebsite())
                        .industry("Technology & Campus Hiring")
                        .build()));

        String rolesText = master.getRoles() != null && !master.getRoles().isBlank()
                ? master.getRoles()
                : (master.getRolesList() != null && !master.getRolesList().isEmpty()
                    ? String.join(", ", master.getRolesList()) : "Software Engineer");

        String pkgDetails = null;
        if (master.getPackageMin() != null && master.getPackageMax() != null) {
            pkgDetails = String.format("CTC: %.1f - %.1f LPA", master.getPackageMin(), master.getPackageMax());
        } else if (master.getPackageMax() != null) {
            pkgDetails = String.format("CTC: %.1f LPA", master.getPackageMax());
        }

        PlacementDrive synced = PlacementDrive.builder()
                .instituteDriveId(master.getId())
                .company(company)
                .title(master.getTitle() != null ? master.getTitle() : (compName + " Campus Drive"))
                .description("Master Institutional Drive • Location: " + (master.getLocation() != null ? master.getLocation() : "On-Campus / Hybrid"))
                .jobRoles(rolesText)
                .packageDetails(pkgDetails)
                .status(master.getStatus() != null ? master.getStatus() : "UPCOMING")
                .driveDate(master.getDriveDate() != null ? master.getDriveDate() : LocalDate.now().plusDays(14))
                .build();
        return createDrive(synced);
    }

    @Transactional
    public PlacementDrive createDrive(PlacementDrive drive) {
        if (drive.getCompany() == null) {
            String cname = (drive.getCompanyName() != null && !drive.getCompanyName().isBlank())
                    ? drive.getCompanyName().trim()
                    : "Campus Partner";
            Company resolved = companyRepository.findByNameIgnoreCase(cname)
                    .orElseGet(() -> companyRepository.save(Company.builder()
                            .name(cname)
                            .industry("Technology & Campus Hiring")
                            .build()));
            drive.setCompany(resolved);
        }
        if ((drive.getPackageDetails() == null || drive.getPackageDetails().isBlank()) && drive.getPackageLpa() != null) {
            drive.setPackageDetails(String.format("CTC: %.1f LPA", drive.getPackageLpa()));
        }
        if (drive.getJobRoles() == null || drive.getJobRoles().isBlank()) {
            drive.setJobRoles(drive.getTitle() != null ? drive.getTitle() : "Graduate Engineer");
        }
        PlacementDrive saved = driveRepository.save(drive);

        // Auto-seed standard recruitment stages
        List<PlacementStage> defaultStages = List.of(
                PlacementStage.builder().driveId(saved.getId()).stageOrder(1).stageName("Registration & Resume Screening").stageType("REGISTRATION").status("ACTIVE").venueOrLink("Portal").build(),
                PlacementStage.builder().driveId(saved.getId()).stageOrder(2).stageName("Pre-Placement Talk (PPT)").stageType("PPT").status("PENDING").venueOrLink("Auditorium / Online").build(),
                PlacementStage.builder().driveId(saved.getId()).stageOrder(3).stageName("Online Technical Assessment").stageType("ONLINE_TEST").status("PENDING").venueOrLink("Testing Portal").build(),
                PlacementStage.builder().driveId(saved.getId()).stageOrder(4).stageName("Technical Interview Round 1").stageType("TECHNICAL_INTERVIEW_1").status("PENDING").venueOrLink("Virtual Rooms").build(),
                PlacementStage.builder().driveId(saved.getId()).stageOrder(5).stageName("Technical Interview Round 2").stageType("TECHNICAL_INTERVIEW_2").status("PENDING").venueOrLink("Virtual Rooms").build(),
                PlacementStage.builder().driveId(saved.getId()).stageOrder(6).stageName("HR & Leadership Discussion").stageType("HR_INTERVIEW").status("PENDING").venueOrLink("Panel Rooms").build()
        );
        stageRepository.saveAll(defaultStages);

        return saved;
    }

    @Transactional
    public PlacementDrive updateDrive(Long id, PlacementDrive req) {
        PlacementDrive existing = getDriveById(id);
        existing.setTitle(req.getTitle());
        existing.setDescription(req.getDescription());
        existing.setJobRoles(req.getJobRoles());
        existing.setPackageDetails(req.getPackageDetails());
        existing.setStatus(req.getStatus());
        existing.setDriveDate(req.getDriveDate());
        if (req.getCompany() != null) {
            existing.setCompany(req.getCompany());
        }
        return driveRepository.save(existing);
    }

    @Transactional
    public PlacementDrive updateDriveStatus(Long id, String status) {
        PlacementDrive existing = getDriveById(id);
        existing.setStatus(status.toUpperCase().trim());
        return driveRepository.save(existing);
    }

    @Transactional
    public void deleteDrive(Long id) {
        PlacementDrive existing = getDriveById(id);
        driveRepository.delete(existing);
    }
}
