package com.ccms.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "calls")
public class CallEntity {
    @Id
    @Column(name = "call_uuid", length = 36)
    private String callUuid;

    @Column(name = "device_uuid", nullable = false, length = 36)
    private String deviceUuid;

    @Column(name = "employee_id", length = 36)
    private String employeeId;

    @Column(name = "phone_number", length = 64)
    private String phoneNumber;

    @Column(name = "caller_number", length = 64)
    private String callerNumber;

    @Column(name = "receiver_number", length = 64)
    private String receiverNumber;

    @Column(name = "caller_name", length = 150)
    private String callerName;

    @Column(name = "receiver_name", length = 150)
    private String receiverName;

    @Column(nullable = false, length = 16)
    private String direction;

    @Column(name = "call_state", nullable = false, length = 24)
    private String callState;

    @Column(name = "call_start_utc", nullable = false)
    private long callStartUtc;

    @Column(name = "call_answer_utc")
    private Long callAnswerUtc;

    @Column(name = "call_end_utc")
    private Long callEndUtc;

    @Column(name = "ring_duration_ms", nullable = false)
    private long ringDurationMs;

    @Column(name = "connected_duration_ms", nullable = false)
    private long connectedDurationMs;

    @Column(name = "sim_slot_index")
    private Integer simSlotIndex;

    @Column(name = "recording_status", nullable = false, length = 32)
    private String recordingStatus;

    @Column(name = "recording_uuid", length = 36)
    private String recordingUuid;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public String getCallUuid() { return callUuid; }
    public void setCallUuid(String v) { this.callUuid = v; }
    public String getDeviceUuid() { return deviceUuid; }
    public void setDeviceUuid(String v) { this.deviceUuid = v; }
    public String getEmployeeId() { return employeeId; }
    public void setEmployeeId(String v) { this.employeeId = v; }
    public String getPhoneNumber() { return phoneNumber; }
    public void setPhoneNumber(String v) { this.phoneNumber = v; }
    public String getCallerNumber() { return callerNumber; }
    public void setCallerNumber(String v) { this.callerNumber = v; }
    public String getReceiverNumber() { return receiverNumber; }
    public void setReceiverNumber(String v) { this.receiverNumber = v; }
    public String getCallerName() { return callerName; }
    public void setCallerName(String v) { this.callerName = v; }
    public String getReceiverName() { return receiverName; }
    public void setReceiverName(String v) { this.receiverName = v; }
    public String getDirection() { return direction; }
    public void setDirection(String v) { this.direction = v; }
    public String getCallState() { return callState; }
    public void setCallState(String v) { this.callState = v; }
    public long getCallStartUtc() { return callStartUtc; }
    public void setCallStartUtc(long v) { this.callStartUtc = v; }
    public Long getCallAnswerUtc() { return callAnswerUtc; }
    public void setCallAnswerUtc(Long v) { this.callAnswerUtc = v; }
    public Long getCallEndUtc() { return callEndUtc; }
    public void setCallEndUtc(Long v) { this.callEndUtc = v; }
    public long getRingDurationMs() { return ringDurationMs; }
    public void setRingDurationMs(long v) { this.ringDurationMs = v; }
    public long getConnectedDurationMs() { return connectedDurationMs; }
    public void setConnectedDurationMs(long v) { this.connectedDurationMs = v; }
    public Integer getSimSlotIndex() { return simSlotIndex; }
    public void setSimSlotIndex(Integer v) { this.simSlotIndex = v; }
    public String getRecordingStatus() { return recordingStatus; }
    public void setRecordingStatus(String v) { this.recordingStatus = v; }
    public String getRecordingUuid() { return recordingUuid; }
    public void setRecordingUuid(String v) { this.recordingUuid = v; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant v) { this.updatedAt = v; }
}
