package br.com.datacomparator;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

final class SqlScript implements AutoCloseable {
    private final Path path;
    private final int commitEvery;
    private BufferedWriter output;
    private long count;

    SqlScript(Path path, int commitEvery) {
        this.path = path;
        this.commitEvery = commitEvery;
    }

    long count() {
        return count;
    }

    void writeInsert(String table, List<SqlCommand.Field> values) throws IOException {
        openIfNeeded();
        SqlCommand.writeInsert(output, table, values);
        commandWritten();
    }

    void writeUpdate(String table, List<SqlCommand.Field> values, List<SqlCommand.Condition> conditions)
            throws IOException {
        openIfNeeded();
        SqlCommand.writeUpdate(output, table, values, conditions);
        commandWritten();
    }

    private void commandWritten() throws IOException {
        count++;
        if (commitEvery > 0 && count % commitEvery == 0) {
            output.write("COMMIT;\n\n");
        }
    }

    private void openIfNeeded() throws IOException {
        if (output != null) {
            return;
        }
        output = Files.newBufferedWriter(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        output.write("""
                SET DEFINE OFF
                SET AUTOCOMMIT OFF
                SET SQLBLANKLINES ON
                WHENEVER SQLERROR EXIT FAILURE ROLLBACK
                """);
        for (String sessionSetting : Oracle.SESSION_SETTINGS) {
            output.write(sessionSetting + ";\n");
        }
        output.write("\n");
    }

    void finish() throws IOException {
        if (output != null && commitEvery > 0 && count % commitEvery != 0) {
            output.write("COMMIT;\n");
        }
    }

    @Override
    public void close() throws IOException {
        if (output != null) {
            output.close();
        }
    }
}
