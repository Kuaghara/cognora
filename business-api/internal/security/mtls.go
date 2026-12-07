package security

import (
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"strings"
)

// LoadTLSCertificateWithIdentity loads a service certificate and verifies that
// its leaf identity matches the configured service name. This prevents a
// service from silently presenting another service's certificate.
func LoadTLSCertificateWithIdentity(
	certPath string,
	keyPath string,
	expectedIdentity string,
) (tls.Certificate, error) {
	certificate, err := tls.LoadX509KeyPair(certPath, keyPath)
	if err != nil {
		return tls.Certificate{}, fmt.Errorf("load TLS key pair: %w", err)
	}
	if len(certificate.Certificate) == 0 {
		return tls.Certificate{}, errors.New("TLS certificate chain is empty")
	}
	leaf, err := x509.ParseCertificate(certificate.Certificate[0])
	if err != nil {
		return tls.Certificate{}, fmt.Errorf("parse TLS leaf certificate: %w", err)
	}
	if err := VerifyCertificateIdentity(leaf, expectedIdentity); err != nil {
		return tls.Certificate{}, err
	}
	certificate.Leaf = leaf
	return certificate, nil
}

// VerifyCertificateIdentity requires the leaf common name to exactly match the
// configured service identity. Hostname/SAN verification remains the TLS
// stack's responsibility.
func VerifyCertificateIdentity(certificate *x509.Certificate, expectedIdentity string) error {
	if certificate == nil {
		return errors.New("peer certificate is missing")
	}
	expectedIdentity = strings.TrimSpace(expectedIdentity)
	if expectedIdentity == "" {
		return errors.New("expected certificate identity is required")
	}
	actual := strings.TrimSpace(certificate.Subject.CommonName)
	if actual == "" {
		return errors.New("peer certificate has no common name")
	}
	if actual != expectedIdentity {
		return fmt.Errorf(
			"peer certificate identity %q does not match expected identity %q",
			actual,
			expectedIdentity,
		)
	}
	return nil
}

// VerifyVerifiedPeerIdentity checks the leaf of the first verified chain. The
// TLS stack must have already completed chain and hostname validation.
func VerifyVerifiedPeerIdentity(chains [][]*x509.Certificate, expectedIdentity string) error {
	if len(chains) == 0 || len(chains[0]) == 0 {
		return errors.New("TLS peer has no verified certificate chain")
	}
	return VerifyCertificateIdentity(chains[0][0], expectedIdentity)
}
