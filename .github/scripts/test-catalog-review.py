#!/usr/bin/env python3
"""Runs steps of catalog-review.yml as the workflow does, on a report of the test's own.

A reusable workflow can't call a script of this repository from another one, so its steps are inline;
and a run of it here can neither fail on purpose nor be a fork's. This takes the steps out of the
file, runs them with the environment each case gives them, and reads what they leave.
"""
import os
import pathlib
import re
import subprocess
import tempfile

import yaml

ROOT = pathlib.Path(__file__).resolve().parents[2]
STEPS = yaml.safe_load((ROOT / ".github/workflows/catalog-review.yml").read_text())["jobs"]["review"]["steps"]
REPORT = (
    '| `rows` | default | new error | clipped | <img src="@@LIVERY_PREVIEWS@@/rows.marked-0.png" width="160"> |\n\n'
    "Every case: [checks.md](@@LIVERY_PREVIEWS@@/checks.md)\n"
    "![Theme a before and after](@@LIVERY_PREVIEWS@@/theme-0-0.png)\n"
)


def step(name):
    return next(s for s in STEPS if s.get("name", "").startswith(name))


def run(name, temp, **env):
    """A step's script, as Actions runs it: its exit code and what it printed."""
    script = step(name)["run"]
    assert "${{" not in script, f"{name}: an expression in the script; pass it through env"
    done = subprocess.run(
        ["bash", "--noprofile", "--norc", "-eo", "pipefail", "-c", script],
        env={"PATH": os.environ["PATH"], "RUNNER_TEMP": str(temp), "GITHUB_STEP_SUMMARY": f"{temp}/summary",
             "GITHUB_OUTPUT": f"{temp}/output", "GITHUB_ENV": f"{temp}/env", **env},
        cwd=temp, capture_output=True, text=True,
    )
    return done.returncode, done.stdout + done.stderr


def report(**env):
    with tempfile.TemporaryDirectory() as d:
        temp = pathlib.Path(d)
        (temp / "review.md").write_text(REPORT)
        code, said = run("Report", temp, **{"BASE_URL": "", "PAGE_URL": "", "CHANNEL_URL": "", "NAME": "", **env})
        assert code == 0, said
        text = (temp / "summary").read_text()
        assert text == (temp / "review.md").read_text(), "the summary and the comment say the same"
        assert "@@" not in text, text
        return text


def check(cli, **env):
    """The check step with a stand-in CLI (bash; $1 is its command): the step's exit code, its outputs, what it said."""
    with tempfile.TemporaryDirectory() as d:
        temp = pathlib.Path(d)
        livery = temp / "livery"
        livery.write_text("#!/usr/bin/env bash\n" + cli)
        livery.chmod(0o755)
        (temp / "output").touch()
        code, said = run("Check against", temp, **{
            "LIVERY": str(livery), "SOURCE": "catalog", "BASE": "", "INSPECT": "", "PREVIEWS": "true", "PREVIEW_SIZE": "",
            "CHECKS": "all", "FAIL_ON": "", "ANIMATE": "", "SOURCE_ARTIFACT": "yes", "BASE_ARTIFACT": "yes", **env})
        return code, dict(l.split("=", 1) for l in (temp / "output").read_text().splitlines()), said


# Published: images from the preview branch's commit, the matrix as GitHub's page of it.
text = report(BASE_URL="https://raw.githubusercontent.com/o/r/abc", PAGE_URL="https://github.com/o/r/blob/abc")
assert '<img src="https://raw.githubusercontent.com/o/r/abc/rows.marked-0.png" width="160">' in text, text
assert "[checks.md](https://github.com/o/r/blob/abc/checks.md)" in text, text
assert "artifact" not in text, text

# A fork's pull request, or a token that can't write: nothing is published, and the artifact has the files.
text = report(NAME="wear")
assert "`rows.marked-0.png`" in text and "Every case: `checks.md`" in text and "`theme-0-0.png`" in text, text
assert "`livery-previews-wear` artifact" in text, text

# No report (the CLI never ran): said, not a second failure on top of the first.
with tempfile.TemporaryDirectory() as d:
    code, said = run("Report", pathlib.Path(d), BASE_URL="", PAGE_URL="", CHANNEL_URL="", NAME="")
    assert code == 0 and "No report" in said, said

# The policy reaches the CLI only when set, and its exit code reaches the last step with the report written.
FAILS = '''[ "$1" = review ] || { echo '{}'; exit 0; }
mkdir -p "$RUNNER_TEMP/previews"; echo '{}' > "$RUNNER_TEMP/previews/findings.json"
case " $* " in *" --fail-on new-errors "*) exit 2 ;; *" --fail-on "*) exit 64 ;; esac
'''
assert check(FAILS)[1] == {"code": "0", "changed": "false"}
assert check(FAILS, FAIL_ON="none")[1]["code"] == "0"
code, out, said = check(FAILS, FAIL_ON="new-errors")
assert (code, out) == (0, {"code": "2", "changed": "true"}), said
# A policy nothing would apply fails: no checks, no previews, or a CLI that ignores the option.
assert check(FAILS, FAIL_ON="new-errors", CHECKS="")[0] == 1
assert check(FAILS, FAIL_ON="new-errors", PREVIEWS="false")[0] == 1
code, out, said = check("echo '{}'", FAIL_ON="new-errors")
assert out["code"] == "64" and "livery-version" in said, said

with tempfile.TemporaryDirectory() as d:
    for exit_code, words in (("2", "new errors"), ("1", "found problems")):
        code, said = run("Fail when", pathlib.Path(d), CODE=exit_code)
        assert code == 1 and words in said, said

# The evidence outlives a failure, and nothing a fork's token can't do is tried for one.
for name in ("Report", "Upload the previews", "Fail when"):
    assert "!cancelled()" in step(name)["if"], name
for name in ("Publish the previews", "Comment on the pull request", "Build the pull request's channel"):
    assert re.search(r"head\.repo\.full_name == github\.repository", step(name)["if"]), name
assert STEPS[-1]["name"].startswith("Fail when"), "the verdict comes last, after what it is about is kept"
print("ok")
