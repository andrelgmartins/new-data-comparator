package br.com.datacomparator;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

final class TableOutput implements AutoCloseable {
    record Counts(long inserts, long updates) {}

    private final String qualifiedTable;
    private final Path logPath;
    private final SqlScript inserts;
    private final SqlScript updates;
    private Csv log;

    TableOutput(Config config, Config.Table table, Path directory, String runId) {
        qualifiedTable = Oracle.qualified(config.target().schema(), table.name());
        String prefix = table.name() + "__";
        logPath = directory.resolve(prefix + "LOG__" + runId + ".csv");
        inserts = new SqlScript(directory.resolve(prefix + "INSERT__" + runId + ".SQL"), config.commitEvery());
        updates = new SqlScript(directory.resolve(prefix + "UPDATE__" + runId + ".SQL"), config.commitEvery());
    }

    void openLog() throws IOException {
        log = new Csv(logPath);
        log.row("resultado", "chave_json", "colunas_alteradas");
    }

    String keyJson(List<String> names, List<Object> key) throws IOException {
        var fields = new LinkedHashMap<String, Object>();
        for (int i = 0; i < key.size(); i++) {
            Object value = key.get(i);
            fields.put(names.get(i), value instanceof BigDecimal decimal ? decimal.toPlainString() : value);
        }
        return Config.JSON.writeValueAsString(fields);
    }

    void record(String identity, TableComparator.RowComparison result) throws IOException {
        String changedColumns = "";
        switch (result.status()) {
            case INSERT -> inserts.writeInsert(qualifiedTable, result.values());
            case UPDATE -> {
                updates.writeUpdate(qualifiedTable, result.values(), result.conditions());
                changedColumns = result.values().stream().map(field -> field.column().name())
                        .collect(Collectors.joining(","));
            }
            case SEM_ALTERACAO, SOMENTE_NO_DESTINO -> {}
        }
        log.row(result.status().name(), identity, changedColumns);
    }

    long insertCount() {
        return inserts.count();
    }

    Counts finish() throws IOException {
        inserts.finish();
        updates.finish();
        return new Counts(inserts.count(), updates.count());
    }

    @Override
    public void close() throws IOException {
        try (Csv tableLog = log; inserts; updates) {
            // Os arquivos são fechados antes da publicação.
        }
    }
}
