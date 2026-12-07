package com.firebreak.timeline.internal.record;

import com.firebreak.common.IncidentEvent;
import com.firebreak.timeline.internal.command.Outbox;

/**
 * Extra work the recorder does for events that move the key timestamps (IncidentDeclared, IncidentStateChanged,
 * KeyTimestampsCorrected, PageAcknowledged, ...). Called inside the same transaction as the entry insert, only for an
 * event that was newly recorded (a redelivery never reaches a hook). An event that is not of interest is ignored without any
 * remote call.
 */
public interface LifecycleHook {

    void onLifecycle(IncidentEvent event, Outbox out);
}
