import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * GitHub User Activity CLI.
 *
 * <p>Fetches a GitHub user's recent public activity from the GitHub REST API
 * and prints a human-readable summary to the terminal.
 *
 * <pre>{@code
 *   github-activity <username>
 * }</pre>
 *
 * Uses only the JDK (java.net.http + a hand-written {@link Json} parser) — no
 * external libraries.
 */
public class GitHubActivity {

    private static final String API = "https://api.github.com/users/%s/events";
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    public static void main(String[] args) {
        if (args.length != 1 || args[0].isBlank() || args[0].startsWith("-")) {
            printUsage();
            System.exit(args.length == 0 ? 1 : 64); // 64 = EX_USAGE
            return;
        }

        String username = args[0].trim();
        try {
            String body = fetchEvents(username);
            Object parsed = Json.parse(body);
            if (!(parsed instanceof List<?> events)) {
                fail("Unexpected response from GitHub API.");
                return;
            }
            if (events.isEmpty()) {
                System.out.println("No recent public activity found for " + username + ".");
                return;
            }
            for (Object event : events) {
                if (event instanceof Map<?, ?> map) {
                    String line = describe(map);
                    if (line != null) {
                        System.out.println("- " + line);
                    }
                }
            }
        } catch (UserFacingException e) {
            fail(e.getMessage());
        } catch (java.net.http.HttpTimeoutException e) {
            fail("Request to GitHub timed out. Check your connection and try again.");
        } catch (IOException e) {
            fail("Network error while contacting GitHub: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail("Request was interrupted.");
        } catch (RuntimeException e) {
            fail("Failed to read GitHub response: " + e.getMessage());
        }
    }

    /** Performs the HTTP GET and validates the status code. */
    private static String fetchEvents(String username) throws IOException, InterruptedException {
        String url = String.format(API, URLEncoder.encode(username, StandardCharsets.UTF_8));
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(TIMEOUT)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "github-activity-cli")
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        return switch (status) {
            case 200 -> response.body();
            case 404 -> throw new UserFacingException("User '" + username + "' not found on GitHub.");
            case 403, 429 -> throw new UserFacingException(rateLimitMessage(response));
            case 401 -> throw new UserFacingException("Authentication failed (401).");
            default -> throw new UserFacingException("GitHub API returned HTTP " + status + ".");
        };
    }

    private static String rateLimitMessage(HttpResponse<String> response) {
        String remaining = response.headers().firstValue("x-ratelimit-remaining").orElse(null);
        if ("0".equals(remaining)) {
            return "GitHub API rate limit exceeded. Please wait a while and try again.";
        }
        return "Access to the GitHub API was denied (HTTP " + response.statusCode() + ").";
    }

    /**
     * Turns a single event object into a human-readable sentence, or returns
     * {@code null} for event types we don't render.
     */
    private static String describe(Map<?, ?> event) {
        String type = str(event.get("type"));
        String repo = repoName(event);
        Map<?, ?> payload = event.get("payload") instanceof Map<?, ?> p ? p : Map.of();
        if (type == null) {
            return null;
        }

        return switch (type) {
            case "PushEvent" -> {
                Integer commits = null;
                if (payload.get("commits") instanceof List<?> list && !list.isEmpty()) {
                    commits = list.size();
                } else if (payload.get("size") instanceof Number n) {
                    commits = n.intValue();
                }
                if (commits == null) {
                    yield "Pushed to " + repo;
                }
                yield "Pushed " + commits + " " + plural(commits, "commit", "commits") + " to " + repo;
            }
            case "CreateEvent" -> {
                String refType = str(payload.get("ref_type")); // repository | branch | tag
                if ("repository".equals(refType)) {
                    yield "Created repository " + repo;
                }
                String ref = str(payload.get("ref"));
                yield "Created " + (refType == null ? "a ref" : refType)
                        + (ref != null ? " " + ref : "") + " in " + repo;
            }
            case "DeleteEvent" -> {
                String refType = str(payload.get("ref_type"));
                String ref = str(payload.get("ref"));
                yield "Deleted " + (refType == null ? "a ref" : refType)
                        + (ref != null ? " " + ref : "") + " in " + repo;
            }
            case "IssuesEvent" -> {
                String action = str(payload.get("action"));
                yield capitalize(action == null ? "Updated" : action) + " an issue in " + repo;
            }
            case "IssueCommentEvent" -> "Commented on an issue in " + repo;
            case "PullRequestEvent" -> {
                String action = str(payload.get("action"));
                boolean merged = payload.get("pull_request") instanceof Map<?, ?> pr
                        && Boolean.TRUE.equals(pr.get("merged"));
                if ("closed".equals(action) && merged) {
                    yield "Merged a pull request in " + repo;
                }
                yield capitalize(action == null ? "Updated" : action) + " a pull request in " + repo;
            }
            case "PullRequestReviewEvent" -> "Reviewed a pull request in " + repo;
            case "PullRequestReviewCommentEvent" -> "Commented on a pull request in " + repo;
            case "CommitCommentEvent" -> "Commented on a commit in " + repo;
            case "WatchEvent" -> "Starred " + repo;
            case "ForkEvent" -> "Forked " + repo;
            case "PublicEvent" -> "Made " + repo + " public";
            case "ReleaseEvent" -> {
                String action = str(payload.get("action"));
                yield capitalize(action == null ? "Released" : action) + " a release in " + repo;
            }
            case "MemberEvent" -> "Updated collaborators on " + repo;
            case "GollumEvent" -> "Updated the wiki in " + repo;
            default -> {
                // Fall back to a readable form of the raw event type.
                String label = type.endsWith("Event") ? type.substring(0, type.length() - 5) : type;
                yield label + " activity in " + repo;
            }
        };
    }

    private static String repoName(Map<?, ?> event) {
        if (event.get("repo") instanceof Map<?, ?> repo) {
            String name = str(repo.get("name"));
            if (name != null) {
                return name;
            }
        }
        return "an unknown repository";
    }

    // ---- small helpers -------------------------------------------------

    private static String str(Object o) {
        return o instanceof String s ? s : null;
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static String plural(int n, String singular, String plural) {
        return n == 1 ? singular : plural;
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static void printUsage() {
        System.err.println("""
                GitHub Activity CLI

                Usage:
                  github-activity <username>

                Example:
                  github-activity kamranahmedse""");
    }

    private static void fail(String message) {
        System.err.println("Error: " + message);
        System.exit(1);
    }

    /** Signals an error whose message is safe and meant to be shown to the user. */
    private static final class UserFacingException extends RuntimeException {
        UserFacingException(String message) {
            super(message);
        }
    }
}
