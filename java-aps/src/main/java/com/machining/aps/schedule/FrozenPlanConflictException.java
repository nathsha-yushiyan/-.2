package com.machining.aps.schedule;

/** A frozen or locked task cannot be reproduced without explicit planner intervention. */
public class FrozenPlanConflictException extends RuntimeException {
    public FrozenPlanConflictException(String message) {
        super(message);
    }
}
