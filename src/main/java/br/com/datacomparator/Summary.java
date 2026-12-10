package br.com.datacomparator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.List;

final class Summary {
    private static final List<String> FIELDS = List.of(
            "tabela", "inicio", "termino", "duracao_segundos", "status", "lidas_origem",
            "lidas_destino", "comparadas", "inserts_gerados", "updates_gerados",
            "iguais_sem_alteracao", "somente_no_destino", "erro");
    private final String table;
    String start = "";
    String end = "";
    String seconds = "";
    String status = "";
    long sourceRows;
    long targetRows;
    long matched;
    long inserts;
    long updates;
    long unchanged;
    long targetOnly;
    String error = "";

    Summary(String table) {
        this.table = table;
    }

    static void writeHeader(Csv csv) throws IOException {
        csv.row(FIELDS.toArray());
    }

    void writeTo(Csv csv, BufferedWriter text) throws IOException {
        var values = List.of(table, start, end, seconds, status, sourceRows, targetRows, matched,
                inserts, updates, unchanged, targetOnly, error);
        csv.row(values.toArray());
        text.write("[" + table + "]\n");
        for (int i = 1; i < FIELDS.size(); i++) {
            String value = values.get(i).toString().replaceAll("\\R", " ");
            text.write(FIELDS.get(i) + ": " + value + "\n");
        }
        text.write("\n");
    }
}
