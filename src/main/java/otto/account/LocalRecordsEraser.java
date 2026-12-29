package otto.account;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import otto.records.RecordObjects;
import otto.records.RecordsPurge;
import otto.traces.TraceObjects;
import otto.traces.TracesPurge;

@Component
@Profile("!aws")
class LocalRecordsEraser implements RecordsEraser {

    private final RecordsPurge records;
    private final TracesPurge traces;

    LocalRecordsEraser(RecordObjects records, TraceObjects traces) {
        this.records = new RecordsPurge(records);
        this.traces = new TracesPurge(traces);
    }

    @Override
    public void eraseUser(String userId) {
        records.deleteUser(userId);
        traces.deleteUser(userId);
    }
}
