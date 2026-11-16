ALTER TABLE calls ADD COLUMN caller_number VARCHAR(64) NULL;
ALTER TABLE calls ADD COLUMN receiver_number VARCHAR(64) NULL;

CREATE INDEX idx_calls_caller_number ON calls(caller_number);
CREATE INDEX idx_calls_receiver_number ON calls(receiver_number);
