package security

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"errors"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/Kuaghara/cognora/business-api/internal/apperr"
	"github.com/Kuaghara/cognora/business-api/internal/cognorautil"
)

func TestPasswordHashAndCheck(t *testing.T) {
	hash, err := HashPassword("StrongPass!123")
	if err != nil {
		t.Fatalf("HashPassword() error = %v", err)
	}
	if err := CheckPassword(hash, "StrongPass!123"); err != nil {
		t.Fatalf("CheckPassword(valid) error = %v", err)
	}
	if err := CheckPassword(hash, "wrong"); err == nil {
		t.Fatalf("expected error on wrong password")
	}
	if _, err := HashPassword(""); err == nil {
		t.Fatalf("expected error on empty password")
	}
}

func TestAccessAndRefreshTokens(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	secret := []byte("0123456789abcdef0123456789abcdef")

	if _, err := NewAccessSigner([]byte("short"), time.Minute, clk); err == nil {
		t.Fatalf("expected error on short secret")
	}
	signer, err := NewAccessSigner(secret, 15*time.Minute, clk)
	if err != nil {
		t.Fatalf("NewAccessSigner() error = %v", err)
	}
	tok, err := signer.SignAccess("usr-public-1")
	if err != nil {
		t.Fatalf("SignAccess() error = %v", err)
	}
	claims, err := signer.VerifyAccess(tok)
	if err != nil || claims.UserID != "usr-public-1" {
		t.Fatalf("VerifyAccess() = (%+v, %v)", claims, err)
	}
	clk.Advance(16 * time.Minute)
	if _, err := signer.VerifyAccess(tok); !errors.Is(err, apperr.ErrUnauthenticated) {
		t.Fatalf("expired VerifyAccess error = %v, want 4010", err)
	}

	raw, hash, err := GenerateRefreshToken()
	if err != nil || len(raw) < 32 || hash != cognorautil.SHA256Hex(raw) {
		t.Fatalf("GenerateRefreshToken() invalid: raw=%d hash=%s err=%v", len(raw), hash, err)
	}
}

func TestDelegatedTokenRoundtripAndClockSkew(t *testing.T) {
	clk := &cognorautil.FixedClock{Current: time.Date(2026, 12, 4, 12, 0, 0, 0, time.UTC)}
	auth, err := NewDelegatedAuth(DelegatedConfig{
		Secret:    []byte("fedcba9876543210fedcba9876543210"),
		Issuer:    "business-api",
		Audience:  "ai-service",
		TTL:       5 * time.Minute,
		ClockSkew: 30 * time.Second,
		Clock:     clk,
	})
	if err != nil {
		t.Fatalf("NewDelegatedAuth() error = %v", err)
	}

	tok, err := auth.Sign(DelegatedClaims{
		Scope:        ScopeAssistantTurn,
		UserID:       "u1",
		SpaceID:      "s1",
		RunID:        "run-1",
		AllowedTools: []string{"plan_query", "report_query"},
	})
	if err != nil {
		t.Fatalf("Sign() error = %v", err)
	}
	got, err := auth.Verify(tok, "business-api", "ai-service")
	if err != nil {
		t.Fatalf("Verify() error = %v", err)
	}
	if got.UserID != "u1" || got.RunID != "run-1" || len(got.AllowedTools) != 2 {
		t.Fatalf("unexpected claims: %+v", got)
	}
	if _, err := auth.Verify(tok, "wrong-iss", "ai-service"); !errors.Is(err, apperr.ErrUnauthenticated) {
		t.Fatalf("wrong issuer error = %v, want 4010", err)
	}

	// Within 30s skew after 5m expiry still passes; beyond 30s fails.
	clk.Advance(5*time.Minute + 15*time.Second)
	if _, err := auth.Verify(tok, "business-api", "ai-service"); err != nil {
		t.Fatalf("expected skew grace to pass: %v", err)
	}
	clk.Advance(20 * time.Second)
	if _, err := auth.Verify(tok, "business-api", "ai-service"); !errors.Is(err, apperr.ErrUnauthenticated) {
		t.Fatalf("expected expired after skew to fail, got %v", err)
	}

	ctx := WithDelegated(context.Background(), got)
	fromCtx, ok := DelegatedFrom(ctx)
	if !ok || fromCtx.RunID != "run-1" {
		t.Fatalf("DelegatedFrom() = (%+v, %v)", fromCtx, ok)
	}
}

func TestMTLSHandshakeAndRejectMissingFiles(t *testing.T) {
	if _, err := NewClientCreds(MTLSConfig{}); err == nil {
		t.Fatalf("expected error when mTLS config is empty")
	}

	dir := t.TempDir()
	caPath, caCert, caKey := writeTestCA(t, dir)
	srvCert, srvKey := writeTestLeaf(t, dir, "server", "ai-service", caCert, caKey)
	cliCert, cliKey := writeTestLeaf(t, dir, "client", "business-api", caCert, caKey)

	srvTLS, err := LoadServerTLS(MTLSConfig{
		CertPath:       srvCert,
		KeyPath:        srvKey,
		CACertPath:     caPath,
		ExpectedPeerCN: "business-api",
	})
	if err != nil {
		t.Fatalf("LoadServerTLS() error = %v", err)
	}
	cliTLS, err := LoadClientTLS(MTLSConfig{
		CertPath:       cliCert,
		KeyPath:        cliKey,
		CACertPath:     caPath,
		ServerName:     "ai-service",
		ExpectedPeerCN: "ai-service",
	})
	if err != nil {
		t.Fatalf("LoadClientTLS() error = %v", err)
	}

	if err := runTLSHandshake(srvTLS, cliTLS); err != nil {
		t.Fatalf("expected valid mTLS handshake to succeed: %v", err)
	}

	badPeerTLS, err := LoadServerTLS(MTLSConfig{
		CertPath:       srvCert,
		KeyPath:        srvKey,
		CACertPath:     caPath,
		ExpectedPeerCN: "other-service",
	})
	if err != nil {
		t.Fatalf("LoadServerTLS(badPeer) error = %v", err)
	}
	if err := runTLSHandshake(badPeerTLS, cliTLS); err == nil {
		t.Fatalf("expected mismatched peer CN to fail handshake")
	}
}

func runTLSHandshake(srvCfg, cliCfg *tls.Config) error {
	ln, err := tls.Listen("tcp", "127.0.0.1:0", srvCfg)
	if err != nil {
		return err
	}
	defer func() { _ = ln.Close() }()

	errCh := make(chan error, 1)
	go func() {
		conn, acceptErr := ln.Accept()
		if acceptErr != nil {
			errCh <- acceptErr
			return
		}
		defer func() { _ = conn.Close() }()
		_ = conn.SetDeadline(time.Now().Add(3 * time.Second))
		tlsConn := conn.(*tls.Conn)
		if hsErr := tlsConn.Handshake(); hsErr != nil {
			errCh <- hsErr
			return
		}
		_, _ = tlsConn.Write([]byte("ok"))
		errCh <- nil
	}()

	dialer := &net.Dialer{Timeout: 3 * time.Second}
	cli, err := tls.DialWithDialer(dialer, "tcp", ln.Addr().String(), cliCfg)
	if err != nil {
		if srvErr := <-errCh; srvErr != nil {
			return errors.Join(err, srvErr)
		}
		return err
	}
	defer func() { _ = cli.Close() }()
	_ = cli.SetDeadline(time.Now().Add(3 * time.Second))
	buf := make([]byte, 2)
	_, readErr := cli.Read(buf)
	srvErr := <-errCh
	if srvErr != nil {
		return srvErr
	}
	return readErr
}

func writeTestCA(t *testing.T, dir string) (string, *x509.Certificate, *ecdsa.PrivateKey) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: "cognora-test-ca"},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(time.Hour),
		IsCA:                  true,
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageCRLSign,
		BasicConstraintsValid: true,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	cert, err := x509.ParseCertificate(der)
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "ca.crt")
	writePEM(t, path, "CERTIFICATE", der)
	return path, cert, key
}

func writeTestLeaf(
	t *testing.T,
	dir, name, cn string,
	caCert *x509.Certificate,
	caKey *ecdsa.PrivateKey,
) (string, string) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(time.Now().UnixNano()),
		Subject:      pkix.Name{CommonName: cn},
		DNSNames:     []string{cn},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth, x509.ExtKeyUsageClientAuth},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, caCert, &key.PublicKey, caKey)
	if err != nil {
		t.Fatal(err)
	}
	keyDER, err := x509.MarshalECPrivateKey(key)
	if err != nil {
		t.Fatal(err)
	}
	certPath := filepath.Join(dir, name+".crt")
	keyPath := filepath.Join(dir, name+".key")
	writePEM(t, certPath, "CERTIFICATE", der)
	writePEM(t, keyPath, "EC PRIVATE KEY", keyDER)
	return certPath, keyPath
}

func writePEM(t *testing.T, path, blockType string, der []byte) {
	t.Helper()
	data := pem.EncodeToMemory(&pem.Block{Type: blockType, Bytes: der})
	if err := os.WriteFile(path, data, 0o600); err != nil {
		t.Fatal(err)
	}
}
