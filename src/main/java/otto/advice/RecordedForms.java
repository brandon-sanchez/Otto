package otto.advice;

import java.util.Optional;

import otto.records.DecisionRecord;

/**
 * A writer of advice that can hand back the form behind one of its
 * Decision Records, so the recorded evidence can be asked about again
 * under today's instructions and judged by the same checks.
 */
public interface RecordedForms {

    /**
     * Returns today's form for a recorded run, or empty when another
     * writer made the record or it lacks what the form's checks need.
     */
    Optional<AdviceForm<?>> formFor(DecisionRecord record);
}
