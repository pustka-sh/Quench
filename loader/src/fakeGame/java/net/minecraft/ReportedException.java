package net.minecraft;

/** Like vanilla's, the exception a crash travels in; here it carries a message instead of a crash report. */
public class ReportedException extends RuntimeException {
    public ReportedException(String message) {
        super(message);
    }
}
