package splittheline.server.demo;

/**
 * @param code stable name of what went wrong
 * @param reason more precise than the code, or null
 * @param message for a developer. It may change.
 */
record ApiError(String code, String reason, String message) {}
