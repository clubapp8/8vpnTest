package main

import (
	"crypto/rand"
	"encoding/binary"
	"errors"
	"strings"
)

// buildDNSQuery makes a recursive query for name and qtype (1 = A, 65 = HTTPS).
func buildDNSQuery(name string, qtype uint16) []byte {
	b := make([]byte, 12, 64)
	rand.Read(b[0:2])
	b[2], b[5] = 0x01, 0x01 // RD, one question
	for _, l := range strings.Split(strings.TrimSuffix(name, "."), ".") {
		b = append(b, byte(len(l)))
		b = append(b, l...)
	}
	b = append(b, 0)
	b = binary.BigEndian.AppendUint16(b, qtype)
	b = binary.BigEndian.AppendUint16(b, 1)
	return b
}

func skipName(b []byte, off int) (int, error) {
	for {
		if off >= len(b) {
			return 0, errors.New("dns: short name")
		}
		l := int(b[off])
		switch {
		case l == 0:
			return off + 1, nil
		case l&0xC0 == 0xC0:
			return off + 2, nil
		default:
			off += 1 + l
		}
	}
}

// dnsOK reports whether resp answers query: same id, a response, no error.
func dnsOK(query, resp []byte) bool {
	return len(resp) >= 12 && len(query) >= 2 && resp[0] == query[0] && resp[1] == query[1] &&
		resp[2]&0x80 != 0 && resp[3]&0x0F == 0
}

// echFromHTTPS returns the ECHConfigList (SvcParam 5) of the first HTTPS record in resp.
func echFromHTTPS(resp []byte) ([]byte, error) {
	if len(resp) < 12 {
		return nil, errors.New("dns: short response")
	}
	qd, an := int(binary.BigEndian.Uint16(resp[4:])), int(binary.BigEndian.Uint16(resp[6:]))
	off := 12
	var err error
	for i := 0; i < qd; i++ {
		if off, err = skipName(resp, off); err != nil {
			return nil, err
		}
		off += 4
	}
	for i := 0; i < an; i++ {
		if off, err = skipName(resp, off); err != nil {
			return nil, err
		}
		if off+10 > len(resp) {
			return nil, errors.New("dns: short record")
		}
		typ := binary.BigEndian.Uint16(resp[off:])
		rdlen := int(binary.BigEndian.Uint16(resp[off+8:]))
		off += 10
		if off+rdlen > len(resp) {
			return nil, errors.New("dns: short rdata")
		}
		rd := resp[off : off+rdlen]
		off += rdlen
		if typ != 65 || len(rd) < 3 {
			continue
		}
		p, err := skipName(rd, 2) // priority, then the target name
		if err != nil {
			return nil, err
		}
		for p+4 <= len(rd) {
			key := binary.BigEndian.Uint16(rd[p:])
			l := int(binary.BigEndian.Uint16(rd[p+2:]))
			p += 4
			if p+l > len(rd) {
				break
			}
			if key == 5 {
				return append([]byte(nil), rd[p:p+l]...), nil
			}
			p += l
		}
	}
	return nil, errors.New("no ECH config in the HTTPS record")
}
