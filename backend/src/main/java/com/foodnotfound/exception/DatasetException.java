package com.foodnotfound.exception;

/**
 * Thrown when a Member 2 dataset TXT file is missing, corrupt or fails its schema check.
 *
 * Plan Section 6.3: loaders skip bad lines and count them; if a required file is
 * unusable (e.g. campus_boundary.txt missing one of the four EXCLUDE_ALL compounds)
 * the pipeline must STOP rather than build a dataset with incomplete geometry.
 */
public class DatasetException extends RuntimeException {

    public DatasetException(String message) {
        super(message);
    }

    public DatasetException(String message, Throwable cause) {
        super(message, cause);
    }
}
