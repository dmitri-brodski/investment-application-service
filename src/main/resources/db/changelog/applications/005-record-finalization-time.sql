--liquibase formatted sql

--changeset applications:005 endDelimiter://
ALTER TABLE applications ADD COLUMN finalized_at TIMESTAMPTZ(6)
    CONSTRAINT applications_finalized_at_check CHECK (finalized_at IS NULL OR status <> 'PENDING')//

CREATE FUNCTION reconcile_application_finalized_at(target_id UUID DEFAULT NULL) RETURNS VOID
LANGUAGE SQL
BEGIN ATOMIC
    UPDATE applications AS application
    SET finalized_at = event.occurred_at
    FROM application_outbox AS event
    WHERE application.id = event.application_id
      AND (target_id IS NULL OR application.id = target_id)
      AND application.status IN ('APPROVED', 'REJECTED')
      AND application.finalized_at IS NULL
      AND event.event_type = 'APPLICATION_FINALIZED'
      AND event.schema_version = 1
      AND event.payload @> jsonb_build_object(
          'eventId', event.event_id, 'eventType', event.event_type, 'schemaVersion', event.schema_version,
          'applicationId', application.id, 'requesterId', application.requester_id, 'status', application.status
      )
      AND (event.payload->>'resolutionReason') IS NOT DISTINCT FROM application.resolution_reason
      AND event.occurred_at = CASE
          WHEN event.payload->>'occurredAt' ~ '^[+-]?[0-9]{4,}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z$'
            AND pg_input_is_valid(event.payload->>'occurredAt', 'timestamptz')
          THEN (event.payload->>'occurredAt')::TIMESTAMPTZ
      END;
END//

-- Older writers update the application before inserting its finalization event in the same transaction.
CREATE FUNCTION reconcile_application_finalized_at_on_insert() RETURNS TRIGGER
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
BEGIN
    PERFORM reconcile_application_finalized_at(NEW.application_id);
    RETURN NEW;
END;
$$//

CREATE TRIGGER reconcile_application_finalized_at_on_insert
    AFTER INSERT ON application_outbox
    FOR EACH ROW WHEN (NEW.event_type = 'APPLICATION_FINALIZED')
    EXECUTE FUNCTION reconcile_application_finalized_at_on_insert()//

--changeset applications:006
SELECT reconcile_application_finalized_at();
