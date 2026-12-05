package com.digitaldropkick.pocket;

import org.json.JSONObject;

import java.util.Locale;

/** Classify only known Termux outcomes. Never print raw command output or private paths. */
final class BackendCheck {
    static final String SCHEMA = "dd-pocket-backend-install-v1";

    enum Result {
        MATCH("Direct check passed. All installed executable fingerprints match."),
        DIFFERENT(
                "The installed utilities belong to a different build. Use this release’s backend"
                    + " installer."),
        INCOMPLETE(
                "The helper ran but one or more utilities are missing, unreadable or"
                    + " non-executable."),
        ABSENT("Termux could not find the helper executable. Install this release’s backend."),
        PERMISSION(
                "Termux could not execute the helper. Check file permissions through the local"
                    + " installer."),
        POLICY(
                "Termux blocked external applications. Managed Wi-Fi is available. The bridge is"
                    + " optional."),
        UNKNOWN(
                "Termux did not verify the installed utilities. Review the local installer"
                    + " receipt."),
        TIMEOUT(
                "No reply from Termux. Its notification may explain why. Installation and policy"
                    + " are unverified.");
        final String text;

        Result(String text) {
            this.text = text;
        }
    }

    static Result classify(int service, int exit, String output, String detail) {
        String line = output == null || output.length() > 160 ? "" : output.trim();
        String error =
                detail == null
                        ? ""
                        : detail.substring(0, Math.min(detail.length(), 4096))
                                .toLowerCase(Locale.ROOT);
        if (service == -1 && exit == 0 && DashboardActivity.matchesBackend(line))
            return Result.MATCH;
        if (error.contains("allow-external-apps")) return Result.POLICY;
        if (line.equals("dd-pocket-backend-v1 unavailable")) return Result.INCOMPLETE;
        if (service == -1 && exit == 0 && line.matches("dd-pocket-backend-v[0-9]+ [0-9a-f]{64}"))
            return Result.DIFFERENT;
        if (exit == 127
                || error.contains("no such file")
                || error.contains("does not exist")
                || error.contains("not found")) return Result.ABSENT;
        if (exit == 126 || error.contains("permission denied") || error.contains("not executable"))
            return Result.PERMISSION;
        return Result.UNKNOWN;
    }

    static String receipt(JSONObject j) {
        if (j == null) return "No installer receipt loaded. Link the Termux reports folder below.";
        String digest = j.optString("fingerprint"), stamp = j.optString("installed_utc");
        if (!SCHEMA.equals(j.optString("schema"))
                || !digest.matches("[0-9a-f]{64}")
                || !stamp.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z"))
            return "Invalid installer receipt.";
        String policy;
        switch (j.optString("external_policy")) {
            case "enabled":
                policy = "external commands enabled at install";
                break;
            case "disabled":
            case "default_disabled":
                policy = "external commands disabled at install";
                break;
            default:
                policy = "external policy unverified at install";
        }
        return (digest.equals(BuildConfig.BACKEND_ID)
                        ? "Matched this release at installation"
                        : "Different release at installation")
                + " · "
                + stamp
                + "\n"
                + policy
                + ".";
    }
}
