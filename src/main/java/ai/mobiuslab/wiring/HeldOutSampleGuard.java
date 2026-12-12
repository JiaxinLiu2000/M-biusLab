package ai.mobiuslab.wiring;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.driver.SampleGuard;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.safety.referee.RefereeService;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** {@link SampleGuard} backed by the referee: mock instruments refuse samples that are HELD_OUT task inputs. */
@Component
public class HeldOutSampleGuard implements SampleGuard {

    private final RefereeService referee;
    private final MonitorBus monitor;

    /** Creates the guard; the referee is resolved lazily to avoid bean cycles. */
    public HeldOutSampleGuard(@Lazy RefereeService referee, MonitorBus monitor) {
        this.referee = referee;
        this.monitor = monitor;
    }

    /** Throws FORBIDDEN (and emits a REFEREE SAFETY_VERDICT event) when the sample is a held-out input. */
    @Override
    public void check(String sampleId, String sequence) {
        if (referee.isHeldOutSample(sampleId, sequence)) {
            monitor.emit(MonitorEvent.of(SourceKind.REFEREE, "referee", null, EventType.SAFETY_VERDICT,
                    "Mock lab refused held-out sample " + sampleId));
            throw new MobiusException(ErrorCode.FORBIDDEN, "Sample " + sampleId + " belongs to a held-out evaluation set");
        }
    }
}
