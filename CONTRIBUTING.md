# Contributing
Thanks for helping make roads accountable! 🙏

## Ways to help
- **Ride with the app** and leave "Contribute to India's pothole map" on.
- **Fix authority contacts**: open an *Authority contact correction* issue (or a PR to `data/authorities.json` in dear-gormint-web) with an **official source link** (gov.in / nic.in / official city site). Unverified emails are rejected.
- **Verify potholes** on https://deargormint.com/map ("Still there" / "Fixed").
- **Code**: pick an issue labelled `good first issue` or `help wanted`.

## Rules for code changes
1. Fork, create a branch, open a pull request to `main`. **Nobody can push or merge to `main` directly**; every PR needs the owner's approval (`CODEOWNERS`).
2. CI must be green (build + unit tests).
3. Never commit secrets, keystores, service-account files or deployment identifiers. Deployment credentials live only in protected GitHub environments.
4. Keep changes focused; describe what you tested.

## Release pipeline
Merges to `main` (and a daily run from `main`) build, test and publish automatically. Release notes are written by an AI step from the merged PRs and reviewed in the run summary.
