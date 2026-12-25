# Integrated import, naming and catalogue pipeline

The pipeline is deliberately conservative:

1. A completed torrent is journaled before its handle is released.
2. Each video file is parsed and matched against TMDB using an exact normalized title.
3. Only one unambiguous identity with sufficient metadata receives a canonical movie/episode path.
4. Unknown, ambiguous, multi-episode, and season-pack files retain their original relative path and are flagged for review.
5. The existing SAF mover verifies the copied file with SHA-256 before deleting the source.

Current scope of this change: a pure, independently tested import planner. It does not yet perform TMDB requests, persist catalogue records, or alter the running import service. Those integration steps must be added before this pipeline is considered complete.
