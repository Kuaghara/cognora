package security

import (
	"crypto/x509"
	"crypto/x509/pkix"
	"strings"
	"testing"
)

func TestVerifyCertificateIdentityAcceptsExactCommonName(t *testing.T) {
	certificate := &x509.Certificate{Subject: pkix.Name{CommonName: "ai-service"}}
	if err := VerifyCertificateIdentity(certificate, "ai-service"); err != nil {
		t.Fatalf("VerifyCertificateIdentity returned error: %v", err)
	}
}

func TestVerifyCertificateIdentityRejectsDifferentCommonName(t *testing.T) {
	certificate := &x509.Certificate{Subject: pkix.Name{CommonName: "business-api"}}
	err := VerifyCertificateIdentity(certificate, "ai-service")
	if err == nil || !strings.Contains(err.Error(), "does not match") {
		t.Fatalf("error = %v, want identity mismatch", err)
	}
}

func TestVerifyVerifiedPeerIdentityRequiresVerifiedChain(t *testing.T) {
	err := VerifyVerifiedPeerIdentity(nil, "ai-service")
	if err == nil || !strings.Contains(err.Error(), "verified certificate chain") {
		t.Fatalf("error = %v, want missing verified chain", err)
	}
}
