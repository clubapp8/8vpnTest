package main

import (
	"context"
	"io"
	"net"
	"net/http"
	"time"
)

// serveHTTPProxy is a small HTTP/HTTPS proxy (CONNECT and plain requests) that dials through the tunnel.
func serveHTTPProxy(ctx context.Context, bind string, a *app) error {
	dial := func(ctx context.Context, network, addr string) (net.Conn, error) {
		return a.dialHost(ctx, network, addr)
	}
	tr := &http.Transport{DialContext: dial, DisableCompression: true, MaxIdleConnsPerHost: 8, IdleConnTimeout: 30 * time.Second}
	srv := &http.Server{
		Addr: bind,
		Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			if r.Method == http.MethodConnect {
				up, err := dial(r.Context(), "tcp", r.Host)
				if err != nil {
					http.Error(w, err.Error(), http.StatusBadGateway)
					return
				}
				hj, ok := w.(http.Hijacker)
				if !ok {
					up.Close()
					http.Error(w, "no hijack", http.StatusInternalServerError)
					return
				}
				c, _, err := hj.Hijack()
				if err != nil {
					up.Close()
					return
				}
				c.Write([]byte("HTTP/1.1 200 Connection Established\r\n\r\n"))
				done := make(chan struct{}, 2)
				go func() { io.Copy(up, c); done <- struct{}{} }()
				go func() { io.Copy(c, up); done <- struct{}{} }()
				<-done
				c.Close()
				up.Close()
				return
			}
			if !r.URL.IsAbs() {
				http.Error(w, "proxy request expected", http.StatusBadRequest)
				return
			}
			r.RequestURI = ""
			r.Header.Del("Proxy-Connection")
			rsp, err := tr.RoundTrip(r)
			if err != nil {
				http.Error(w, err.Error(), http.StatusBadGateway)
				return
			}
			defer rsp.Body.Close()
			for k, v := range rsp.Header {
				w.Header()[k] = v
			}
			w.WriteHeader(rsp.StatusCode)
			io.Copy(w, rsp.Body)
		}),
	}
	go func() { <-ctx.Done(); srv.Close() }()
	return srv.ListenAndServe()
}
