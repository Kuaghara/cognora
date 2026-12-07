package security

import (
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"os"
	"strings"

	"google.golang.org/grpc/credentials"
)

// MTLSConfig 指定双向 TLS 所需的证书、私钥、CA 与对端身份校验参数。
type MTLSConfig struct {
	CertPath       string
	KeyPath        string
	CACertPath     string
	ServerName     string
	ExpectedPeerCN string
}

// LoadServerTLS 加载 gRPC 服务端双向 mTLS 配置，强制校验客户端证书与对端 CN。
func LoadServerTLS(cfg MTLSConfig) (*tls.Config, error) {
	cert, pool, err := loadPairAndCA(cfg)
	if err != nil {
		return nil, err
	}
	tlsCfg := &tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{cert},
		ClientCAs:    pool,
		ClientAuth:   tls.RequireAndVerifyClientCert,
	}
	if peerCN := strings.TrimSpace(cfg.ExpectedPeerCN); peerCN != "" {
		tlsCfg.VerifyPeerCertificate = verifyPeerCN(peerCN)
	}
	return tlsCfg, nil
}

// LoadClientTLS 加载 gRPC 客户端双向 mTLS 配置，严格校验服务端 SAN 与 CN。
func LoadClientTLS(cfg MTLSConfig) (*tls.Config, error) {
	if strings.TrimSpace(cfg.ServerName) == "" {
		return nil, errors.New("mTLS client server_name is required")
	}
	cert, pool, err := loadPairAndCA(cfg)
	if err != nil {
		return nil, err
	}
	tlsCfg := &tls.Config{
		MinVersion:   tls.VersionTLS12,
		Certificates: []tls.Certificate{cert},
		RootCAs:      pool,
		ServerName:   strings.TrimSpace(cfg.ServerName),
	}
	if peerCN := strings.TrimSpace(cfg.ExpectedPeerCN); peerCN != "" {
		tlsCfg.VerifyPeerCertificate = verifyPeerCN(peerCN)
	}
	return tlsCfg, nil
}

// NewServerCreds 构造 gRPC 服务端 mTLS 凭据，禁止静默退化为明文。
func NewServerCreds(cfg MTLSConfig) (credentials.TransportCredentials, error) {
	tlsCfg, err := LoadServerTLS(cfg)
	if err != nil {
		return nil, err
	}
	return credentials.NewTLS(tlsCfg), nil
}

// NewClientCreds 构造 gRPC 客户端 mTLS 凭据，禁止静默退化为明文。
func NewClientCreds(cfg MTLSConfig) (credentials.TransportCredentials, error) {
	tlsCfg, err := LoadClientTLS(cfg)
	if err != nil {
		return nil, err
	}
	return credentials.NewTLS(tlsCfg), nil
}

func loadPairAndCA(cfg MTLSConfig) (tls.Certificate, *x509.CertPool, error) {
	certPath := strings.TrimSpace(cfg.CertPath)
	keyPath := strings.TrimSpace(cfg.KeyPath)
	caPath := strings.TrimSpace(cfg.CACertPath)
	if certPath == "" || keyPath == "" || caPath == "" {
		return tls.Certificate{}, nil, errors.New("mTLS cert_path, key_path and ca_cert_path are required")
	}
	cert, err := tls.LoadX509KeyPair(certPath, keyPath)
	if err != nil {
		return tls.Certificate{}, nil, fmt.Errorf("load mTLS key pair: %w", err)
	}
	caPEM, err := os.ReadFile(caPath)
	if err != nil {
		return tls.Certificate{}, nil, fmt.Errorf("read mTLS CA cert: %w", err)
	}
	pool := x509.NewCertPool()
	if !pool.AppendCertsFromPEM(caPEM) {
		return tls.Certificate{}, nil, errors.New("parse mTLS CA cert PEM failed")
	}
	return cert, pool, nil
}

func verifyPeerCN(expectedCN string) func([][]byte, [][]*x509.Certificate) error {
	return func(_ [][]byte, chains [][]*x509.Certificate) error {
		if len(chains) == 0 || len(chains[0]) == 0 {
			return errors.New("peer certificate chain is empty")
		}
		leaf := chains[0][0]
		if leaf.Subject.CommonName != expectedCN {
			return fmt.Errorf("unexpected peer CN %q, want %q", leaf.Subject.CommonName, expectedCN)
		}
		return nil
	}
}
