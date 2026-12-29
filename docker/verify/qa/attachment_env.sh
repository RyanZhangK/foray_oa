# Source from an actual QA entrypoint with the absolute repository root as $1.
# Disable xtrace before reading the private transport; never echo or log it.
set +x
_foray_qa_entry_env=$(python3 -B "$1/docker/verify/qa/attachment_db.py" entry-env) || return 1
# The helper emits only fixed export names and shell-quoted, validated values.
eval "$_foray_qa_entry_env" || return 1
unset _foray_qa_entry_env
