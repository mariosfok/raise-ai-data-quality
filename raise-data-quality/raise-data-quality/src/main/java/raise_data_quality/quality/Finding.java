package raise_data_quality.quality;

public record Finding(
        String source,      // "java" ή "ai"
        String dimension,
        String issue,
        int row,            // 0 means the problem is about the whole dataset
        String column,
        String value,
        String explanation,
        String severity,
        String origin,      // "maDMP" or "data"
        String note         // written by the AI at the end
) {

    public static Finding of(String dimension, String issue, int row, String column,
                             String value, String explanation, String severity, String origin) {
        return new Finding("java", dimension, issue, row, column, value, explanation, severity, origin, null);
    }

    public Finding withNote(String note) {
        return new Finding("java", dimension, issue, row, column, value, explanation, severity, origin, note);
    }
}