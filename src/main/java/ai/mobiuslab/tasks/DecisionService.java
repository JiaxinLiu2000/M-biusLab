package ai.mobiuslab.tasks;

import ai.mobiuslab.common.Actor;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Escalates questions to the user and lets agents block (on virtual threads) until answered. */
public interface DecisionService {

    /** Opens a decision request and emits a USER_ESCALATION monitor event. */
    UserDecision request(String boardId, Actor requester, String question, List<String> options,
                         Map<String, Object> context);

    /** Records the answer and wakes waiters; CONFLICT if not OPEN, VALIDATION if not an allowed option. */
    UserDecision answer(String decisionId, String answer, Actor user);

    /** Blocks until answered or the timeout elapses; empty on timeout. */
    Optional<UserDecision> await(String decisionId, Duration timeout);

    /** All OPEN decisions, oldest first. */
    List<UserDecision> open();
}
