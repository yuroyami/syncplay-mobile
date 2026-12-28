#!/bin/bash
# Sets up an Ubuntu 24.04 server for the web app and its bridge. It is safe to run it again.
# scripts/deploy_web.py fills in DOMAIN, then prints this file or runs it over SSH as root.
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a

# Another web server, for example from a ready-made image, would keep Caddy from starting.
other=$(ss -Hltnp '( sport = :80 or sport = :443 )' | grep -v '"caddy"' || true)
if [ -n "$other" ]; then
    echo "Another program uses port 80 or 443. Start from a clean Ubuntu image, or remove it:" >&2
    echo "$other" >&2
    exit 1
fi

apt=(apt-get -y -o DPkg::Lock::Timeout=300 -o Dpkg::Options::=--force-confold)
"${apt[@]}" update
"${apt[@]}" upgrade
"${apt[@]}" install caddy openjdk-21-jre-headless rsync ufw unattended-upgrades

cat > /etc/caddy/Caddyfile <<'EOF'
{
    servers {
        # No HTTP/3: in tests, large files often stalled over it, and HTTP/2 was fast each time.
        protocols h1 h2
    }
}

# Caddy gets the certificate by itself. It writes no access log.
DOMAIN {
    # A browser that used HTTP/3 here before forgets it.
    header Alt-Svc clear
    encode gzip
    # The files keep their names between versions, so a browser must ask for a newer one.
    header Cache-Control no-cache
    handle_path /bridge/* {
        reverse_proxy 127.0.0.1:8080
    }
    handle {
        root * /srv/synkplay
        file_server {
            precompressed br gzip
        }
    }
}
EOF

cat > /etc/systemd/system/synkplay-bridge.service <<'EOF'
[Unit]
Description=Synkplay web bridge
After=network-online.target
Wants=network-online.target
ConditionPathExists=/opt/synkplay/webBridge.jar

[Service]
ExecStart=/usr/bin/java -Xmx128m -jar /opt/synkplay/webBridge.jar --origin https://DOMAIN --trust-proxy
Restart=always
RestartSec=3
DynamicUser=yes
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
PrivateDevices=yes
MemoryMax=400M

[Install]
WantedBy=multi-user.target
EOF

# The user who runs the setup with sudo can deploy later without root rights.
mkdir -p /srv/synkplay /opt/synkplay
deployer=${SUDO_USER:-root}
chown -R "$deployer": /srv/synkplay /opt/synkplay
if [ "$deployer" != root ]; then
    rule=$(mktemp)
    echo "$deployer ALL=(root) NOPASSWD: /usr/bin/systemctl restart synkplay-bridge" > "$rule"
    visudo -cf "$rule"
    install -m 440 "$rule" /etc/sudoers.d/synkplay-deploy
    rm "$rule"
fi

# SSH can listen on another port than 22. A closed SSH port would lock the owner out.
mkdir -p /run/sshd
ssh_ports=$(sshd -T | awk '$1 == "port" { print $2 }')
[ -n "$ssh_ports" ]
for port in $ssh_ports 80; do
    ufw allow "$port/tcp"
done
ufw allow 443
ufw --force enable

systemctl daemon-reload
systemctl enable synkplay-bridge
systemctl restart caddy
echo "The server is ready."
