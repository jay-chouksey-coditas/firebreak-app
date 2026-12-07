package com.firebreak.people.api;

/** A way to reach a person directly, or the on-call tool itself (TOOL). */
public enum PageChannel {
    PUSH, SLACK, SMS, VOICE, TOOL
}
