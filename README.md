# GitHub User Activity CLI

A simple command-line tool that fetches a GitHub user's recent public activity
from the GitHub REST API and prints it to the terminal.

Built with **plain Java 21** — only the JDK is used (`java.net.http.HttpClient`
plus a small hand-written JSON parser). No external libraries or frameworks.

> Solution for the [GitHub User Activity](https://roadmap.sh/projects/github-user-activity)
> project from roadmap.sh.

## Requirements

- JDK 21 or newer (`java -version`)

## Usage

Using the launcher script (compiles automatically):

```bash
./github-activity <username>
```

Example:

```bash
./github-activity kamranahmedse
```

Sample output:

```
- Pushed 3 commits to kamranahmedse/developer-roadmap
- Opened an issue in kamranahmedse/developer-roadmap
- Starred kamranahmedse/developer-roadmap
- ...
```

### Without the script

```bash
javac -d out src/*.java
java -cp out GitHubActivity <username>
```

Java 21 can also run a single source file directly, but since the project is
split across two files, compile both first as shown above.

## How it works

1. Sends an HTTP GET to `https://api.github.com/users/<username>/events`.
2. Parses the JSON response with the bundled [`Json`](src/Json.java) parser.
3. Renders each event as a readable line (see [`GitHubActivity`](src/GitHubActivity.java)).

### Supported event types

`PushEvent`, `CreateEvent`, `DeleteEvent`, `IssuesEvent`, `IssueCommentEvent`,
`PullRequestEvent` (including merges), `PullRequestReviewEvent`,
`PullRequestReviewCommentEvent`, `CommitCommentEvent`, `WatchEvent` (star),
`ForkEvent`, `PublicEvent`, `ReleaseEvent`, `MemberEvent`, `GollumEvent`.
Any other event type falls back to a generic readable line.

## Error handling

The CLI exits with a non-zero status and a clear message for:

- Missing or invalid arguments
- Unknown username (HTTP 404)
- Rate limiting / access denied (HTTP 403 / 429)
- Network failures and timeouts
- Malformed responses

## Notes

The GitHub events API is unauthenticated here, so it is subject to a low rate
limit (60 requests/hour per IP) and only returns recent public events.
