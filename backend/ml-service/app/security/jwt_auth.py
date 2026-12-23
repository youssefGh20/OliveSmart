import logging
from typing import Any, Callable, Optional

import jwt
from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

from app.config import Settings

logger = logging.getLogger(__name__)
_bearer = HTTPBearer(auto_error=False)


class InternalJwtVerifier:
    """
    Validates technical RS256 JWTs issued by Auth Service:
    - RS256 signature via JWKS (or injected public key for tests)
    - iss == auth_issuer
    - exp / iat / nbf timestamps (5s clock skew, matching Java services)
    - aud contains olivesmart-internal
    - token_kind == 'service'
    - required scope present in 'scope' or 'scp'
    """

    def __init__(
        self,
        issuer: str,
        audience: str,
        jwks_uri: Optional[str] = None,
        public_key: Any = None,
        leeway_seconds: int = 5,
    ) -> None:
        self.issuer = issuer
        self.audience = audience
        self.leeway_seconds = leeway_seconds
        self._static_public_key = public_key
        self._jwk_client = (
            jwt.PyJWKClient(jwks_uri, cache_keys=True, lifespan=300, timeout=5)
            if public_key is None and jwks_uri
            else None
        )

    def verify(self, token: str, required_scope: str) -> dict[str, Any]:
        try:
            header = jwt.get_unverified_header(token)
            if header.get("alg") != "RS256":
                raise HTTPException(
                    status_code=status.HTTP_401_UNAUTHORIZED,
                    detail="Unsupported JWT signing algorithm",
                )

            if self._static_public_key is not None:
                signing_key = self._static_public_key
            elif self._jwk_client is not None:
                signing_key = self._jwk_client.get_signing_key_from_jwt(token).key
            else:
                raise HTTPException(
                    status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                    detail="JWKS verifier is not configured",
                )

            claims: dict[str, Any] = jwt.decode(
                token,
                signing_key,
                algorithms=["RS256"],
                audience=self.audience,
                issuer=self.issuer,
                leeway=self.leeway_seconds,
                options={"require": ["exp", "iat", "iss", "aud", "sub"]},
            )
        except HTTPException:
            raise
        except jwt.PyJWKClientConnectionError as exc:
            logger.warning("Failed to fetch JWKS from Auth Service: %s", type(exc).__name__)
            raise HTTPException(
                status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
                detail="Authentication key store unavailable",
            ) from exc
        except jwt.InvalidTokenError as exc:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or expired bearer token",
            ) from exc

        # Reject non-service tokens (human tokens, ID tokens)
        if claims.get("token_kind") != "service":
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Service token required",
            )

        scopes = _extract_scopes(claims)
        if required_scope not in scopes:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail=f"Missing required scope: {required_scope}",
            )
        return claims


def _extract_scopes(claims: dict[str, Any]) -> set[str]:
    raw = claims.get("scope")
    if isinstance(raw, str):
        return {s for s in raw.strip().split() if s}
    if isinstance(raw, list):
        return {str(s) for s in raw if s}
    scp = claims.get("scp")
    if isinstance(scp, list):
        return {str(s) for s in scp if s}
    return set()


def require_service_scope(required_scope: str) -> Callable:
    def _dependency(
        request: Request,
        credentials: Optional[HTTPAuthorizationCredentials] = Depends(_bearer),
    ) -> dict[str, Any]:
        if credentials is None or credentials.scheme.lower() != "bearer" or not credentials.credentials:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Bearer token required",
            )
        verifier: InternalJwtVerifier = request.app.state.jwt_verifier
        return verifier.verify(credentials.credentials, required_scope)

    return _dependency


def build_verifier(settings: Settings) -> InternalJwtVerifier:
    return InternalJwtVerifier(
        issuer=settings.auth_issuer,
        audience=settings.internal_audience,
        jwks_uri=settings.jwks_uri,
    )
