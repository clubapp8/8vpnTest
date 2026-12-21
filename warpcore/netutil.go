package main

import "net"

func netSplit(hp string) (string, string, error) { return net.SplitHostPort(hp) }
func netJoin(h, p string) string                 { return net.JoinHostPort(h, p) }
