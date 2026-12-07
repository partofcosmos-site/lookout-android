#!/bin/sh
# setup-termux-hackatime.sh
# Zero-friction Termux & Android editor integration for Lookout Android v3.0.0
# Local WakaTime/Hackatime loopback proxy (http://127.0.0.1:47123)
# Strictly POSIX sh (dash/ash/mksh/bash/zsh compatible).

set -eu

PROXY_HOST="${LOOKOUT_PROXY_HOST:-127.0.0.1}"
PROXY_PORT="${LOOKOUT_PROXY_PORT:-47123}"
TOKEN="${LOOKOUT_TOKEN:-}"
DEFAULT_PROJECT="${LOOKOUT_PROJECT:-}"
DO_WAKATIME_CFG=1
DO_SHELL_HOOK=1
VERIFY_ONLY=0
UNINSTALL=0

WAKATIME_CFG="${HOME}/.wakatime.cfg"
BIN_DIR="${HOME}/.local/bin"
HELPER_BIN="${BIN_DIR}/lookout-heartbeat"
DATA_DIR="${HOME}/.local/share/lookout"
HOOK_FILE="${DATA_DIR}/shell-hook.sh"
MARKER_BEGIN="# >>> lookout-hackatime >>>"
MARKER_END="# <<< lookout-hackatime <<<"

usage() {
    cat <<'EOF'
Usage: setup-termux-hackatime.sh [OPTIONS]

Configure Termux (wakatime-cli, Neovim/Vim, and shell hooks) to send coding
heartbeats to Lookout Android v3.0.0's local loopback proxy (127.0.0.1:47123)
without ever storing your real Hackatime API key on disk.

Options:
  -t, --token <lk_...>   Local proxy token from Lookout Settings (or env LOOKOUT_TOKEN)
  -p, --project <name>   Fallback project name for shell heartbeats outside Git repos
      --host <addr>      Proxy host (default: 127.0.0.1)
      --port <port>      Proxy port (default: 47123)
      --no-wakatime-cfg  Skip writing ~/.wakatime.cfg
      --no-shell-hook    Skip installing bash/zsh prompt hooks
      --verify-only      Check /health, auth, and send a test heartbeat without editing files
      --uninstall        Remove managed shell hooks and ~/.local/bin/lookout-heartbeat
  -h, --help             Show this help message
EOF
}

log_info() { printf '[lookout] %s\n' "$1"; }
log_warn() { printf '[lookout] WARN: %s\n' "$1" >&2; }
log_err()  { printf '[lookout] ERROR: %s\n' "$1" >&2; }

need_cmd() {
    command -v "$1" >/dev/null 2>&1 || {
        log_err "Required command not found: $1 (in Termux: pkg install $1)"
        exit 1
    }
}

parse_args() {
    while [ $# -gt 0 ]; do
        case "$1" in
            -t|--token)
                [ $# -ge 2 ] || { log_err "Missing value for $1"; exit 2; }
                TOKEN="$2"; shift 2 ;;
            -p|--project)
                [ $# -ge 2 ] || { log_err "Missing value for $1"; exit 2; }
                DEFAULT_PROJECT="$2"; shift 2 ;;
            --host)
                [ $# -ge 2 ] || { log_err "Missing value for $1"; exit 2; }
                PROXY_HOST="$2"; shift 2 ;;
            --port)
                [ $# -ge 2 ] || { log_err "Missing value for $1"; exit 2; }
                PROXY_PORT="$2"; shift 2 ;;
            --no-wakatime-cfg) DO_WAKATIME_CFG=0; shift ;;
            --no-shell-hook)   DO_SHELL_HOOK=0; shift ;;
            --verify-only)     VERIFY_ONLY=1; shift ;;
            --uninstall)       UNINSTALL=1; shift ;;
            -h|--help)         usage; exit 0 ;;
            *)
                log_err "Unknown option: $1"
                usage >&2
                exit 2 ;;
        esac
    done
}

base_url() {
    printf 'http://%s:%s' "$PROXY_HOST" "$PROXY_PORT"
}

read_existing_token() {
    if [ -r "$WAKATIME_CFG" ]; then
        awk -F'=' '
            /^\[/ { in_sec = ($0 ~ /^\[settings\][[:space:]]*$/) }
            in_sec && $1 ~ /^[[:space:]]*api_key[[:space:]]*$/ {
                sub(/^[^=]*=/, "")
                gsub(/^[[:space:]]+|[[:space:]]+$/, "")
                print
                exit
            }
        ' "$WAKATIME_CFG"
    fi
}

prompt_token_if_needed() {
    if [ -n "$TOKEN" ]; then
        return 0
    fi
    _existing="$(read_existing_token || true)"
    if [ -n "$_existing" ]; then
        TOKEN="$_existing"
        log_info "Reusing local token from ${WAKATIME_CFG}."
        return 0
    fi
    if [ ! -t 0 ] && [ ! -r /dev/tty ]; then
        log_err "No token provided. Pass --token lk_... or set LOOKOUT_TOKEN."
        exit 2
    fi
    printf 'Paste your Lookout local proxy token (lk_...): ' >/dev/tty
    IFS= read -r TOKEN </dev/tty || true
    TOKEN="$(printf '%s' "$TOKEN" | tr -d '\r\n' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
    if [ -z "$TOKEN" ]; then
        log_err "Empty token. Copy the local proxy token from Lookout Android Settings."
        exit 2
    fi
    case "$TOKEN" in
        lk_*) ;;
        *) log_warn "Token does not start with 'lk_'. Make sure you copied the local proxy token, not your real Hackatime API key." ;;
    esac
}

check_health() {
    _url="$(base_url)/health"
    _resp="$(curl -sS --max-time 3 -w '\n%{http_code}' "$_url" 2>/dev/null || printf '\n000')"
    _code="$(printf '%s\n' "$_resp" | tail -n 1)"
    _body="$(printf '%s\n' "$_resp" | sed '$d')"
    if [ "$_code" = "200" ]; then
        log_info "Proxy reachable at ${_url} -> ${_body}"
        return 0
    fi
    log_warn "Proxy not reachable at ${_url} (HTTP ${_code}). Open Lookout Android and enable the WakaTime Loopback Proxy."
    return 1
}

verify_auth_and_heartbeat() {
    _api="$(base_url)/api/v1"
    _sb="$(curl -sS --max-time 3 -w '\n%{http_code}' \
        -H "Authorization: Bearer ${TOKEN}" \
        "${_api}/users/current/statusbar/today" 2>/dev/null || printf '\n000')"
    _sb_code="$(printf '%s\n' "$_sb" | tail -n 1)"
    _sb_body="$(printf '%s\n' "$_sb" | sed '$d')"
    case "$_sb_code" in
        200) log_info "Auth verified via /statusbar/today -> ${_sb_body}" ;;
        401) log_err "Proxy rejected token (HTTP 401). Re-copy the local proxy token from Lookout Android."; return 1 ;;
        *)   log_warn "Could not reach /statusbar/today (HTTP ${_sb_code})."; return 1 ;;
    esac

    _now="$(date +%s)"
    _proj="${DEFAULT_PROJECT:-termux-setup}"
    _payload="{\"entity\":\"termux-setup-check\",\"type\":\"app\",\"time\":${_now},\"project\":\"${_proj}\",\"language\":\"Shell\",\"category\":\"coding\",\"editor\":\"Termux\",\"operating_system\":\"Android\",\"machine\":\"Android\",\"plugin\":\"lookout-termux-setup/3.0.0\",\"is_write\":false}"
    _hb="$(curl -sS --max-time 4 -w '\n%{http_code}' \
        -X POST \
        -H "Authorization: Bearer ${TOKEN}" \
        -H "Content-Type: application/json" \
        -d "$_payload" \
        "${_api}/users/current/heartbeats" 2>/dev/null || printf '\n000')"
    _hb_code="$(printf '%s\n' "$_hb" | tail -n 1)"
    if [ "$_hb_code" = "202" ] || [ "$_hb_code" = "201" ]; then
        log_info "Test heartbeat accepted (HTTP ${_hb_code})."
        return 0
    fi
    log_err "Test heartbeat failed (HTTP ${_hb_code})."
    return 1
}

write_wakatime_cfg() {
    _api_url="$(base_url)/api/v1"
    _tmp="${WAKATIME_CFG}.tmp.$$"

    if [ -f "$WAKATIME_CFG" ]; then
        _bak="${WAKATIME_CFG}.bak.$(date +%Y%m%d%H%M%S)"
        cp "$WAKATIME_CFG" "$_bak"
        chmod 600 "$_bak"
        log_info "Backed up existing config to ${_bak}"
    fi

    (
        umask 077
        if [ -f "$WAKATIME_CFG" ]; then
            awk -v url="$_api_url" -v key="$TOKEN" '
                BEGIN { in_sec=0; saw_sec=0; wrote_url=0; wrote_key=0 }
                /^\[settings\][[:space:]]*$/ { in_sec=1; saw_sec=1; print; next }
                /^\[/ {
                    if (in_sec) {
                        if (!wrote_url) { print "api_url = " url; wrote_url=1 }
                        if (!wrote_key) { print "api_key = " key; wrote_key=1 }
                    }
                    in_sec=0; print; next
                }
                in_sec && /^[[:space:]]*api_url[[:space:]]*=/ { if (!wrote_url) { print "api_url = " url; wrote_url=1 }; next }
                in_sec && /^[[:space:]]*api_key[[:space:]]*=/ { if (!wrote_key) { print "api_key = " key; wrote_key=1 }; next }
                { print }
                END {
                    if (!saw_sec) { print ""; print "[settings]" }
                    if (!wrote_url) print "api_url = " url
                    if (!wrote_key) print "api_key = " key
                }
            ' "$WAKATIME_CFG" > "$_tmp"
        else
            cat > "$_tmp" <<EOF
[settings]
api_url = ${_api_url}
api_key = ${TOKEN}
heartbeat_rate_limit_seconds = 30
EOF
        fi
        mv "$_tmp" "$WAKATIME_CFG"
        chmod 600 "$WAKATIME_CFG"
    )
    log_info "Wrote ${WAKATIME_CFG} (chmod 600, api_url = ${_api_url})"
}

install_helper_bin() {
    mkdir -p "$BIN_DIR"
    cat > "$HELPER_BIN" <<'EOF'
#!/bin/sh
# lookout-heartbeat: lightweight POSIX client for Lookout Android's 127.0.0.1:47123 proxy.
set -eu

CFG="${WAKATIME_HOME:-$HOME}/.wakatime.cfg"
ENTITY="${PWD}"
TYPE="file"
PROJECT="${LOOKOUT_PROJECT:-}"
LANGUAGE="Other"
CATEGORY="coding"
EDITOR_NAME="Termux"
BRANCH=""
IS_WRITE="true"
PLUGIN="lookout-termux-cli/3.0.0"

while [ $# -gt 0 ]; do
    case "$1" in
        --entity)   ENTITY="$2"; shift 2 ;;
        --type)     TYPE="$2"; shift 2 ;;
        --project)  PROJECT="$2"; shift 2 ;;
        --language) LANGUAGE="$2"; shift 2 ;;
        --category) CATEGORY="$2"; shift 2 ;;
        --editor)   EDITOR_NAME="$2"; shift 2 ;;
        --branch)   BRANCH="$2"; shift 2 ;;
        --is-write) IS_WRITE="$2"; shift 2 ;;
        --plugin)   PLUGIN="$2"; shift 2 ;;
        *) shift ;;
    esac
done

[ -r "$CFG" ] || exit 0

API_URL="$(awk -F'=' '
    /^\[/ { s = ($0 ~ /^\[settings\][[:space:]]*$/) }
    s && $1 ~ /^[[:space:]]*api_url[[:space:]]*$/ {
        sub(/^[^=]*=/, ""); gsub(/^[[:space:]]+|[[:space:]]+$/, ""); print; exit
    }' "$CFG")"
API_KEY="$(awk -F'=' '
    /^\[/ { s = ($0 ~ /^\[settings\][[:space:]]*$/) }
    s && $1 ~ /^[[:space:]]*api_key[[:space:]]*$/ {
        sub(/^[^=]*=/, ""); gsub(/^[[:space:]]+|[[:space:]]+$/, ""); print; exit
    }' "$CFG")"

[ -n "$API_URL" ] && [ -n "$API_KEY" ] || exit 0

if command -v git >/dev/null 2>&1; then
    _git_top="$(git rev-parse --show-toplevel 2>/dev/null || true)"
    if [ -n "$_git_top" ]; then
        [ -n "$PROJECT" ] || PROJECT="$(basename "$_git_top")"
        [ -n "$BRANCH" ] || BRANCH="$(git symbolic-ref --short HEAD 2>/dev/null || git rev-parse --short HEAD 2>/dev/null || true)"
    fi
fi
[ -n "$PROJECT" ] || PROJECT="$(basename "$PWD")"

json_escape() {
    awk 'BEGIN { RS="\0"; ORS="" } {
        gsub(/\\/, "\\\\"); gsub(/"/, "\\\""); gsub(/\t/, "\\t"); gsub(/\r/, "\\r"); gsub(/\n/, "\\n"); print
    }'
}

E_ENTITY="$(printf '%s' "$ENTITY" | json_escape)"
E_TYPE="$(printf '%s' "$TYPE" | json_escape)"
E_PROJECT="$(printf '%s' "$PROJECT" | json_escape)"
E_LANG="$(printf '%s' "$LANGUAGE" | json_escape)"
E_CAT="$(printf '%s' "$CATEGORY" | json_escape)"
E_EDITOR="$(printf '%s' "$EDITOR_NAME" | json_escape)"
E_PLUGIN="$(printf '%s' "$PLUGIN" | json_escape)"
NOW="$(date +%s)"

case "$IS_WRITE" in true|false) ;; *) IS_WRITE="true" ;; esac

BRANCH_JSON=""
if [ -n "$BRANCH" ]; then
    E_BRANCH="$(printf '%s' "$BRANCH" | json_escape)"
    BRANCH_JSON=",\"branch\":\"${E_BRANCH}\""
fi

PAYLOAD="{\"entity\":\"${E_ENTITY}\",\"type\":\"${E_TYPE}\",\"time\":${NOW},\"project\":\"${E_PROJECT}\",\"language\":\"${E_LANG}\",\"category\":\"${E_CAT}\",\"editor\":\"${E_EDITOR}\",\"operating_system\":\"Android\",\"machine\":\"Android\",\"plugin\":\"${E_PLUGIN}\",\"is_write\":${IS_WRITE}${BRANCH_JSON}}"

curl -sS --max-time 2 -o /dev/null \
    -X POST \
    -H "Authorization: Bearer ${API_KEY}" \
    -H "Content-Type: application/json" \
    -d "$PAYLOAD" \
    "${API_URL%/}/users/current/heartbeats" >/dev/null 2>&1 || true
EOF
    chmod 700 "$HELPER_BIN"
    log_info "Installed helper CLI: ${HELPER_BIN}"
}

install_shell_hook() {
    mkdir -p "$DATA_DIR"
    cat > "$HOOK_FILE" <<'EOF'
# Lookout Android Hackatime shell hook (rate-limited, non-blocking)
case ":${PATH}:" in
    *":${HOME}/.local/bin:"*) ;;
    *) PATH="${HOME}/.local/bin:${PATH}"; export PATH ;;
esac

_lookout_shell_heartbeat() {
    _lo_bin="${HOME}/.local/bin/lookout-heartbeat"
    [ -x "$_lo_bin" ] || return 0
    _lo_now="$(date +%s 2>/dev/null || echo 0)"
    _lo_stamp="${TMPDIR:-/tmp}/.lookout_hb_ts"
    _lo_last=0
    [ -r "$_lo_stamp" ] && read -r _lo_last < "$_lo_stamp" 2>/dev/null || true
    if [ $((_lo_now - _lo_last)) -lt 60 ]; then return 0; fi
    printf '%s\n' "$_lo_now" > "$_lo_stamp" 2>/dev/null || true
    ("$_lo_bin" --entity "$PWD" --type app --language Shell --editor Termux --is-write false >/dev/null 2>&1 &)
}

if [ -n "${ZSH_VERSION:-}" ]; then
    case " ${precmd_functions[*]:-} " in
        *" _lookout_shell_heartbeat "*) ;;
        *) precmd_functions="${precmd_functions:+${precmd_functions} }_lookout_shell_heartbeat" ;;
    esac
elif [ -n "${BASH_VERSION:-}" ]; then
    case ";${PROMPT_COMMAND:-};" in
        *";_lookout_shell_heartbeat;"*) ;;
        *) PROMPT_COMMAND="_lookout_shell_heartbeat${PROMPT_COMMAND:+;${PROMPT_COMMAND}}" ;;
    esac
fi
EOF
    chmod 644 "$HOOK_FILE"

    _wired=0
    for _rc in "${HOME}/.bashrc" "${HOME}/.zshrc"; do
        if [ -f "$_rc" ]; then add_rc_block "$_rc"; _wired=1; fi
    done
    if [ "$_wired" -eq 0 ]; then
        case "$(basename "${SHELL:-sh}")" in
            zsh)  add_rc_block "${HOME}/.zshrc" ;;
            bash) add_rc_block "${HOME}/.bashrc" ;;
            *)    add_rc_block "${HOME}/.profile" ;;
        esac
    fi
}

add_rc_block() {
    _target="$1"
    touch "$_target"
    remove_rc_block "$_target"
    {
        printf '\n%s\n' "$MARKER_BEGIN"
        [ -n "$DEFAULT_PROJECT" ] && printf 'export LOOKOUT_PROJECT="%s"\n' "$DEFAULT_PROJECT"
        printf '[ -r "%s" ] && . "%s"\n' "$HOOK_FILE" "$HOOK_FILE"
        printf '%s\n' "$MARKER_END"
    } >> "$_target"
    log_info "Wired shell hook into ${_target}"
}

remove_rc_block() {
    _target="$1"
    [ -f "$_target" ] || return 0
    _tmp="${_target}.tmp.$$"
    awk -v b="$MARKER_BEGIN" -v e="$MARKER_END" '
        $0 == b { skip=1; next }
        $0 == e { skip=0; next }
        !skip { print }
    ' "$_target" > "$_tmp"
    mv "$_tmp" "$_target"
}

do_uninstall() {
    for _rc in "${HOME}/.bashrc" "${HOME}/.zshrc" "${HOME}/.profile"; do
        if [ -f "$_rc" ]; then remove_rc_block "$_rc"; log_info "Cleaned managed block from ${_rc}"; fi
    done
    rm -f "$HELPER_BIN" "$HOOK_FILE"
    log_info "Removed ${HELPER_BIN} and ${HOOK_FILE}. (~/.wakatime.cfg was left untouched.)"
}

main() {
    parse_args "$@"
    if [ "$UNINSTALL" -eq 1 ]; then do_uninstall; exit 0; fi
    need_cmd curl
    need_cmd awk
    _proxy_up=0
    if check_health; then _proxy_up=1; fi
    prompt_token_if_needed
    if [ "$VERIFY_ONLY" -eq 1 ]; then verify_auth_and_heartbeat; exit $?; fi
    [ "$DO_WAKATIME_CFG" -eq 1 ] && write_wakatime_cfg
    install_helper_bin
    [ "$DO_SHELL_HOOK" -eq 1 ] && install_shell_hook
    if [ "$_proxy_up" -eq 1 ]; then verify_auth_and_heartbeat || true
    else log_warn "Skipped live auth test because proxy is offline. Re-run with --verify-only once Lookout is running."; fi
    log_info "Done. Restart your shell (or run: . \"${HOOK_FILE}\") to activate."
}

main "$@"
