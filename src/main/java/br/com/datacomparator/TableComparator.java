package br.com.datacomparator;

import br.com.oracleheartbeat.OracleHeartbeat;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class TableComparator {
    enum Status { INSERT, UPDATE, SEM_ALTERACAO, SOMENTE_NO_DESTINO }

    record RowComparison(Status status, List<SqlCommand.Field> values, List<SqlCommand.Condition> conditions) {}

    private static final RowComparison UNCHANGED = new RowComparison(Status.SEM_ALTERACAO, List.of(), List.of());
    private static final RowComparison TARGET_ONLY = new RowComparison(Status.SOMENTE_NO_DESTINO, List.of(), List.of());

    private final Config config;
    private final OracleHeartbeat source;
    private final OracleHeartbeat target;

    TableComparator(Config config, OracleHeartbeat source, OracleHeartbeat target) {
        this.config = config;
        this.source = source;
        this.target = target;
    }

    void checkSessions() throws OracleHeartbeat.SessionLost {
        source.check();
        target.check();
    }

    record TablePlan(List<Oracle.Column> columns, List<Oracle.Column> targetProjection,
                     List<Integer> keyIndexes, List<Integer> valueIndexes, List<Integer> guardIndexes,
                     List<SqlCommand.Condition> fixedConditions) {
        List<SqlCommand.Condition> updateConditions(Object[] before) {
            var conditions = new ArrayList<SqlCommand.Condition>();
            for (int index : keyIndexes) {
                conditions.add(new SqlCommand.Condition(columns.get(index), "=", before[index]));
            }
            conditions.addAll(fixedConditions);
            for (int index : guardIndexes) {
                conditions.add(new SqlCommand.Condition(targetProjection.get(index), "=", before[index]));
            }
            return conditions;
        }
    }

    static TablePlan prepareTable(Config.Table table, Map<String, Oracle.Column> sourceMetadata,
                                  Map<String, Oracle.Column> targetMetadata, List<String> keys) {
        var columns = Oracle.validateColumns(sourceMetadata, targetMetadata, keys);
        var fixedConditions = new ArrayList<SqlCommand.Condition>();
        for (var filter : table.filters()) {
            var column = conditionColumn(targetMetadata, filter.column());
            var value = SqlCommand.filterValue(column, filter.operator(), filter.value());
            fixedConditions.add(new SqlCommand.Condition(column, filter.operator(), value));
        }

        var guardColumns = table.guards().stream().map(name -> conditionColumn(targetMetadata, name)).toList();
        var targetProjection = new ArrayList<>(columns);
        for (var column : guardColumns) {
            if (!sourceMetadata.containsKey(column.name())) {
                targetProjection.add(column);
            }
        }
        var guardIndexes = guardColumns.stream().filter(column -> !keys.contains(column.name()))
                .map(targetProjection::indexOf).toList();
        var names = columns.stream().map(Oracle.Column::name).toList();
        var keyIndexes = keys.stream().map(names::indexOf).toList();
        var valueIndexes = new ArrayList<Integer>();
        for (int i = 0; i < names.size(); i++) {
            if (!keyIndexes.contains(i)) {
                valueIndexes.add(i);
            }
        }
        return new TablePlan(columns, targetProjection, keyIndexes, valueIndexes, guardIndexes, fixedConditions);
    }

    static RowComparison compareRow(TablePlan plan, Object[] before, Object[] after) {
        if (before == null) {
            return new RowComparison(Status.INSERT, insertFields(plan.columns(), after), List.of());
        }

        var changes = changedFields(plan.columns(), before, after, plan.valueIndexes());
        if (changes.isEmpty()) {
            return UNCHANGED;
        }
        return new RowComparison(Status.UPDATE, changes, plan.updateConditions(before));
    }

    TableOutput.Counts compare(Config.Table table, TableOutput output, Summary summary)
            throws IOException, SQLException {
        var sourceMetadata = Oracle.columns(source, config.source().schema(), table.name());
        var targetMetadata = Oracle.columns(target, config.target().schema(), table.name());
        var keys = table.keys().isEmpty()
                ? Oracle.primaryKey(source, config.source().schema(), table.name()) : table.keys();
        var plan = prepareTable(table, sourceMetadata, targetMetadata, keys);
        var targetRows = new LinkedHashMap<List<Object>, Object[]>();
        Oracle.readRows(target, config.target().schema(), table.name(), plan.targetProjection(),
                config.batchSize(), row -> {
                    summary.targetRows++;
                    var identity = key(row, plan.keyIndexes());
                    if (targetRows.putIfAbsent(identity, row) != null) {
                        throw new IllegalArgumentException("Chave duplicada no destino: " + output.keyJson(keys, identity));
                    }
                });

        var sourceKeys = new HashSet<List<Object>>();
        output.openLog();
        Oracle.readRows(source, config.source().schema(), table.name(), plan.columns(), config.batchSize(), row -> {
            summary.sourceRows++;
            var identity = key(row, plan.keyIndexes());
            String id = output.keyJson(keys, identity);
            if (!sourceKeys.add(identity)) {
                throw new IllegalArgumentException("Chave duplicada na origem: " + id);
            }

            var before = targetRows.remove(identity);
            if (before == null) {
                if (output.insertCount() == 0) {
                    checkExtraColumns(targetMetadata, sourceMetadata.keySet());
                }
            } else {
                summary.matched++;
            }

            var result = compareRow(plan, before, row);
            if (result.status() == Status.SEM_ALTERACAO) {
                summary.unchanged++;
            }
            output.record(id, result);
        });

        for (var identity : targetRows.keySet()) {
            output.record(output.keyJson(keys, identity), TARGET_ONLY);
        }
        summary.targetOnly = targetRows.size();
        return output.finish();
    }

    private static Oracle.Column conditionColumn(Map<String, Oracle.Column> target, String name) {
        var column = target.get(name);
        if (column == null) {
            throw new IllegalArgumentException("Coluna de condição ausente no destino: " + name);
        }
        if (!Config.isUnquotedIdentifier(column.name()) || !Oracle.SUPPORTED_TYPES.contains(column.type())) {
            throw new IllegalArgumentException("Coluna de condição incompatível: " + name + " (" + column.type() + ").");
        }
        return column;
    }

    private static List<Object> key(Object[] row, List<Integer> indexes) {
        var result = new ArrayList<Object>(indexes.size());
        for (int index : indexes) {
            Object value = row[index];
            result.add(value instanceof BigDecimal decimal ? decimal.stripTrailingZeros() : value);
        }
        return result;
    }

    private static void checkExtraColumns(Map<String, Oracle.Column> target, Set<String> sourceNames) {
        for (Oracle.Column column : target.values()) {
            if (!sourceNames.contains(column.name()) && !column.nullable() && !column.virtual()
                    && column.identity() == null && column.defaultLength() == null) {
                throw new IllegalArgumentException("Coluna extra obrigatória sem default: " + column.name());
            }
        }
    }

    private static List<SqlCommand.Field> insertFields(List<Oracle.Column> columns, Object[] row) {
        var fields = new ArrayList<SqlCommand.Field>();
        for (int i = 0; i < columns.size(); i++) {
            Oracle.Column column = columns.get(i);
            Object value = row[i];
            if (column.virtual() || column.generatedAlways()) {
                throw new IllegalArgumentException("INSERT não pode preservar a coluna gerada " + column.name());
            }
            if (value == null && (!column.nullable() || column.defaultOnNull())) {
                throw new IllegalArgumentException("INSERT não pode preservar NULL em " + column.name());
            }
            fields.add(new SqlCommand.Field(column, value));
        }
        return fields;
    }

    private static List<SqlCommand.Field> changedFields(List<Oracle.Column> columns, Object[] before,
                                                       Object[] after, List<Integer> indexes) {
        var changes = new ArrayList<SqlCommand.Field>();
        for (int index : indexes) {
            if (equalValues(before[index], after[index])) {
                continue;
            }
            Oracle.Column column = columns.get(index);
            Object value = after[index];
            if (column.virtual() || column.generatedAlways()) {
                throw new IllegalArgumentException("Não é possível atualizar a coluna gerada " + column.name());
            }
            if (value == null && !column.nullable()) {
                throw new IllegalArgumentException("UPDATE não pode gravar NULL em " + column.name());
            }
            changes.add(new SqlCommand.Field(column, value));
        }
        return changes;
    }

    private static boolean equalValues(Object before, Object after) {
        if (before instanceof BigDecimal left && after instanceof BigDecimal right) {
            return left.compareTo(right) == 0;
        }
        if (before instanceof Double left && after instanceof Double right) {
            return left.doubleValue() == right.doubleValue() || left.isNaN() && right.isNaN();
        }
        if (before instanceof Float left && after instanceof Float right) {
            return left.floatValue() == right.floatValue() || left.isNaN() && right.isNaN();
        }
        return Objects.equals(before, after);
    }
}
