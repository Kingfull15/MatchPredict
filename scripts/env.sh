# Sourced by the other scripts: loads config/secrets.env, creating it on first use.
if [[ ! -f config/secrets.env ]]; then
    (umask 077
     sed "s/^SERVER_SECRET=.*/SERVER_SECRET=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')/" \
         config/secrets.env.example > config/secrets.env)
    echo "Created config/secrets.env"
fi
set -a
# shellcheck disable=SC1091
source config/secrets.env
set +a
# An empty key means "not set".
[[ -n ${FOOTBALL_API_KEY:-} ]] || unset FOOTBALL_API_KEY
