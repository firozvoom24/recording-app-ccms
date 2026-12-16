package com.ccms.repository;

import com.ccms.domain.RecordingEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface RecordingRepository extends JpaRepository<RecordingEntity, String>, JpaSpecificationExecutor<RecordingEntity> {
    Optional<RecordingEntity> findByRecordingUuidAndDeletedAtIsNull(String recordingUuid);
    Optional<RecordingEntity> findByCallUuid(String callUuid);
    List<RecordingEntity> findByDeletedAtIsNull();

    long countByDeletedAtIsNullAndStatusIn(Collection<String> statuses);

    @Query("SELECT COALESCE(SUM(r.fileSizeBytes), 0) FROM RecordingEntity r WHERE r.deletedAt IS NULL")
    long sumTotalStorageBytes();
}
