#!/bin/sh
set -eu

project_root="$(CDPATH='' cd -- "$(dirname -- "$0")/../.." && pwd -P)"
config_path="$project_root/deploy/nginx/nginx.conf"
run_dir="$project_root/deploy/nginx/run"

if [ -n "${MARKETPLACE_NGINX_BIN:-}" ]; then
    nginx_bin="$MARKETPLACE_NGINX_BIN"
elif [ -x "$run_dir/bin/nginx" ]; then
    nginx_bin="$run_dir/bin/nginx"
else
    nginx_bin=nginx
fi

# Applies the same config and project prefix for every action.
marketplace_nginx() {
    "$nginx_bin" -e stderr -p "$project_root/" -c "$config_path" "$@"
}

case "${1:-}" in
    test|start|reload)
        if [ ! -f "$project_root/frontend/dist/index.html" ]; then
            printf '%s\n' 'Build the frontend before starting Nginx: npm run build --prefix frontend' >&2
            exit 1
        fi
        mkdir -p "$run_dir"
        marketplace_nginx -t
        case "$1" in
            start) marketplace_nginx ;;
            reload) marketplace_nginx -s reload ;;
        esac
        ;;
    stop)
        marketplace_nginx -s quit
        ;;
    *)
        printf '%s\n' 'Usage: deploy/nginx/manage.sh {test|start|reload|stop}' >&2
        exit 2
        ;;
esac
