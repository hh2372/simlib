package com.verr1.simlib.core.debug.guidance;

import com.verr1.simlib.core.radar.DataLinkMessage;

/**
 * One data-terminal poll result: the freshest uplink message for the designated target
 * (or null when the link is down), plus a human-readable status.
 */
public record DataLinkReceiverOutput(
        boolean hasMessage,
        DataLinkMessage message,
        String status
) {
    public static DataLinkReceiverOutput empty(String status) {
        return new DataLinkReceiverOutput(false, null, status);
    }
}
