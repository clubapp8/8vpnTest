package main

import (
	"strings"
	"testing"
)

func TestReadCredentials(t *testing.T) {
	c, err := readCredentials(strings.NewReader(`{"email":" a@b.c ","password":" p ","remove_device":"d1"}` + "\n"))
	if err != nil {
		t.Fatal(err)
	}
	if c.Email != "a@b.c" || c.Password != " p " || c.RemoveDevice != "d1" {
		t.Fatalf("unexpected credentials: %+v", c)
	}
	for _, input := range []string{"", "secret", `{"email":"a@b.c"}`, `{"password":"p"}`} {
		_, err := readCredentials(strings.NewReader(input))
		if err == nil {
			t.Errorf("readCredentials(%q): no error", input)
		} else if strings.Contains(err.Error(), "secret") {
			t.Errorf("error quotes the input: %v", err)
		}
	}
}

func TestAccountFields(t *testing.T) {
	anonymous := accountFields("", "free", 10)
	if anonymous["logged_in"] != false || anonymous["pro"] != false || anonymous["expires_at"] != nil {
		t.Errorf("anonymous: %v", anonymous)
	}
	pro := accountFields("a@b.c", "pro", 10)
	if pro["logged_in"] != true || pro["pro"] != true || pro["email"] != "a@b.c" || pro["expires_at"] != int64(10) {
		t.Errorf("pro: %v", pro)
	}
}
