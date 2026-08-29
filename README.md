# Transparent HTTP/HTTPS Proxy

A transparent forwarding proxy written in plain Java, with no libraries beyond the JDK.
Clients are pointed at it by DNS rather than by a proxy setting, so their traffic is
intercepted without any configuration on the client machine.

It filters domains, restricts HTTP methods, caches revalidated responses, relays HTTPS by
reading the SNI out of the TLS handshake, and logs every request per client.

![Control panel](docs/control-panel.png)

## How it works

A normal proxy needs the client to know about it. This one does not. A `dnsmasq` server
answers every DNS query with the proxy's own address, so the client opens what it believes
is a direct connection to the origin and reaches the proxy instead.

```
   client                dnsmasq                    proxy                    origin
     |                      |                         |                        |
     |-- who is x.com? ---->|                         |                        |
     |<-- 192.168.56.101 ---|  (every name resolves   |                        |
     |                         to the proxy)          |                        |
     |------------- GET / HTTP/1.1  Host: x.com ----->|                        |
     |                                                |-- resolve real IP ---->|
     |                                                |------ GET / --------->|
     |                                                |<----- 200 ------------|
     |<----------------- 200 (streamed) --------------|                        |
```

Port 80 and port 443 are handled differently:

- **HTTP** is parsed. The proxy reads the request line and headers, resolves the target from
  the absolute URL or the `Host` header, applies its policy, then rebuilds the request and
  forwards it.
- **HTTPS** is not decrypted. The proxy reads only the first TLS record, walks the
  `ClientHello` to the `server_name` extension, and uses that hostname to decide whether to
  allow the connection. If it does, the untouched record is replayed to the origin and the
  two sockets are relayed byte for byte in both directions.

## Features

| | |
|---|---|
| **Transparent interception** | Driven by DNS, so clients need no proxy configuration |
| **Domain filtering** | Block list matches the host exactly or as a parent domain, so blocking `example.com` also blocks `cdn.example.com`. Applied to the HTTP `Host` header and to the HTTPS SNI hostname |
| **Method policy** | `GET`, `HEAD`, `OPTIONS` and `POST` pass. Anything else gets `405` and is never sent to the origin |
| **Blocked responses** | A filtered HTTP host gets `401` without the origin being contacted. A filtered HTTPS host is dropped before the connection is opened |
| **Conditional cache** | `GET` responses carrying `Last-Modified` are stored on disk. Later requests go out with `If-Modified-Since`, and a `304` is served from the cache file |
| **Streaming relay** | Bodies are copied through an 8 KB buffer, so a large download is never held in memory |
| **Per-client logging** | Every request is recorded and can be exported as a text report for one client IP |
| **Web control panel** | Start, stop, add filters, export reports and read recent traffic from the browser |
| **Connection cap** | Concurrent HTTPS relays are limited to 60; past that, connections are refused rather than piling up |

## Running it

Requires a JDK. No build tool, no dependencies.

```bash
javac -d out src/*.java
sudo java -cp out Main
```

Ports 80 and 443 need root. To run unprivileged, pass your own ports as
`HTTP HTTPS PANEL`:

```bash
java -cp out Main 8080 8443 6060
```

The control panel is then at `http://127.0.0.1:6060`.

## DNS setup

`config/dnsmasq.conf` is the configuration used on the proxy machine. Change
`192.168.56.101` to its address and `enp0s8` to its interface:

```conf
no-resolv
interface=enp0s8
bind-interfaces
listen-address=192.168.56.101
filter-AAAA
server=8.8.8.8
address=/#/192.168.56.101
```

`address=/#/<proxy ip>` is the line that makes it transparent: every name resolves to the
proxy. `server=8.8.8.8` keeps an upstream resolver so the proxy itself can still find the
real origin addresses, and `filter-AAAA` drops IPv6 answers so clients do not bypass the
redirect over IPv6.

Copy it into place and point the client's DNS at the proxy machine:

```bash
sudo cp config/dnsmasq.conf /etc/dnsmasq.d/transparent-proxy.conf
sudo systemctl restart dnsmasq
```

## Logs and reports

Requests are logged as:

```
date, client IP, domain, path, method, status
```

HTTPS rows carry the method `HTTPS`, and no path or status, since nothing inside the tunnel
is readable. Exporting a report writes every line for one client to `reports/<CLIENT_IP>.txt`.

![Live traffic](docs/live-traffic.png)

Above: a Windows client at `192.168.56.1` browsing through the proxy. HTTPS rows are resolved
by SNI alone, while the OCSP requests over plain HTTP show full paths and status codes.

## Layout

```
src/
  Main.java           entry point, port arguments, cache index load
  ControlPanel.java   HTTP server for the admin UI
  HttpProxy.java      port 80 listener
  HttpHandler.java    request parsing, filtering, cache revalidation, forwarding
  HttpsProxy.java     port 443 listener
  HttpsHandler.java   TLS ClientHello SNI parser and bidirectional relay
  Storage.java        block list, cache index, logs, reports
config/
  dnsmasq.conf        DNS redirection config
```

State is written next to the working directory: `cache/` for cached bodies and the
`Last-Modified` index, `reports/` for exported client reports.

## Scope

HTTPS is relayed, never decrypted, so the proxy sees hostnames but no content. HTTP parsing
targets the common request shapes rather than the full RFC surface, and requests are
forwarded as HTTP/1.0 with `Connection: close`.

Built for CSE471, Data Communications and Computer Networks.

## License

MIT
