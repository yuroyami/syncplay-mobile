# Use the web app with your own Syncplay server

[Synkplay for the web](https://synkplay.vps.webdock.cloud) joins the official Syncplay servers without
any setup. This guide is for people who run **their own** Syncplay server and want friends to join it
from a browser. Syncplay PC and the Synkplay apps do not need any of this.

A browser cannot open a TCP connection, and a Syncplay server takes only TCP. So a small program has
to stand between them: the **web bridge**. It carries each message between the browser and your server.
You run it next to your server. The web app then finds it by the address of the server, so your friends
type the same address and port as in the other apps.

## What you need

- **A domain name** that leads to your Syncplay server. Your friends have to type this name. The IP
  address does not work, because the browser checks the certificate of the name.
- **A web server** such as nginx, Caddy or Apache. It serves that same name over https on port 443,
  with a valid certificate. The name does not need a website.
- **Java 21 or later.** On Ubuntu and on Debian 13, run `sudo apt install openjdk-21-jre-headless`. For
  another system, get it from [Adoptium](https://adoptium.net).

The examples use `syncplay.example.org` and port `8999`. Put your own name and port in their place.

## 1. Start the bridge

Download the bridge from the latest release. It is part of each release from 0.28.1 on.

```bash
sudo mkdir -p /opt/synkplay
sudo curl -fL -o /opt/synkplay/synkplay-web-bridge.jar https://github.com/yuroyami/syncplay-mobile/releases/latest/download/synkplay-web-bridge.jar
```

Start it by hand first:

```bash
java -Xmx128m -jar /opt/synkplay/synkplay-web-bridge.jar --origin https://synkplay.vps.webdock.cloud --server syncplay.example.org:8999 --trust-proxy
```

It prints `The bridge listens on 127.0.0.1:8080`. If it prints `Address already in use`, another program
has that port. Then add `--port 8090`, and write the same number in step 2.

- `--origin` names the website that may use the bridge. Here it is the public web app.
- `--server` names your Syncplay server, as your friends type it. Repeat the option for each other name
  or port that they use. The bridge connects to no other server.
- `--trust-proxy` tells the bridge to read the address of each visitor from your web server. The bridge
  allows 8 connections for each address.

**If your Syncplay server runs without `--tls`**, write `--plain-server` in place of `--server`. The
connection from the bridge to the server is then not encrypted, and the room shows an open lock. Do this
only when both programs run on the same machine or on a network that you trust.

On Linux, systemd can keep the bridge running. Stop the one that you started by hand (Ctrl+C). Write this
file to `/etc/systemd/system/synkplay-bridge.service`, with your own options in `ExecStart`:

```ini
[Unit]
Description=Synkplay web bridge
After=network-online.target
Wants=network-online.target

[Service]
ExecStart=/usr/bin/java -Xmx128m -jar /opt/synkplay/synkplay-web-bridge.jar --origin https://synkplay.vps.webdock.cloud --server syncplay.example.org:8999 --trust-proxy
Restart=always
RestartSec=3
DynamicUser=yes
ProtectSystem=strict
ProtectHome=yes

[Install]
WantedBy=multi-user.target
```

Then start the service:

```bash
sudo systemctl enable --now synkplay-bridge
```

## 2. Connect it to your web server

Your web server has to pass the path `/synkplay-bridge/` to the bridge, which listens on
`127.0.0.1:8080`. The web app looks only at this path, so do not change it.

**nginx**, inside the `server` block of your domain for port 443:

```nginx
location /synkplay-bridge/ {
    proxy_pass http://127.0.0.1:8080/;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header X-Forwarded-For $remote_addr;
}
```

**Caddy.** This is a whole Caddyfile, because Caddy gets the certificate by itself:

```caddyfile
syncplay.example.org {
    handle_path /synkplay-bridge/* {
        reverse_proxy 127.0.0.1:8080
    }
}
```

**Apache** 2.4.47 or later, inside the `<VirtualHost>` of your domain for port 443. It needs the modules
`proxy` and `proxy_http`:

```apache
ProxyPass "/synkplay-bridge/" "http://127.0.0.1:8080/" upgrade=websocket
```

Reload the web server. Then open `https://syncplay.example.org/synkplay-bridge/health` in a browser. It
shows `OK`.

## 3. Join a room

Open [Synkplay for the web](https://synkplay.vps.webdock.cloud) and choose **Custom**. Type
`syncplay.example.org` and `8999`, then join. Friends in the other apps see you in the same room.

## When it does not work

**The room says "This website cannot connect to that server."** The web app found no bridge for the
address that you typed. Open the `health` address from step 2.

- It does not show `OK`: check the path in your web server, and that port 443 is open to the internet.
- It shows `OK`: the address and the port that you typed must be the same as in `--server`. The value of
  `--origin` must be exactly `https://synkplay.vps.webdock.cloud`.

**The room says "Connection with server failed."** The bridge runs, but it cannot reach your Syncplay
server. Its messages name the reason. With systemd, read them with `sudo journalctl -u synkplay-bridge`.

| Message | What to do |
|---|---|
| `ServerRefused` | Start the Syncplay server, and check its port. |
| `ServerTimedOut` | Check the firewall. Many home routers do not let a computer reach its own public address. Then add the line `127.0.0.1 syncplay.example.org` to `/etc/hosts` and restart the bridge. |
| `ServerNotFound` | Check the name in `--server`. |
| `EncryptionFailed` | The server has no TLS, or its certificate is not valid for this name. Fix the certificate, or use `--plain-server`. |

## Good to know

- The bridge reads the messages that it carries, as your Syncplay server does. It does not store or log
  them.
- Your Syncplay server sees the address of the bridge for each friend who joins from a browser.
- To update the bridge, download it again and restart the service. An older bridge also works with a
  newer web app.
- `java -jar /opt/synkplay/synkplay-web-bridge.jar --help` lists all options.
- You can also host the web app itself. [Developing Synkplay](DEVELOPING.md#host-it) tells you how.
