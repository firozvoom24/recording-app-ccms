package com.ccms.repository;

import com.ccms.domain.RecordingUploadEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface RecordingUploadRepository extends JpaRepository<RecordingUploadEntity, String> {
    Optional<RecordingUploadEntity> findTopByRecordingUuidOrderByCreatedAtDesc(String recordingUuid);
}
