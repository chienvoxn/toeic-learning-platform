from __future__ import annotations

from uuid import UUID

import httpx

from app.core.models import VocabularyCard
from app.core.policy import normalize_lookup_word
from app.core.ports import VocabularyLookupOutcome


class HttpVocabularyClient:
    """Calls GET /ms/v1/vocabulary/lookup using actor's Bearer token (Spec 4)."""

    TIMEOUT_SECONDS = 3.0

    def __init__(
        self,
        base_url: str,
        client: httpx.AsyncClient | None = None,
    ) -> None:
        self._base_url = base_url.rstrip("/")
        self._external_client = client

    async def lookup(self, word: str, bearer_token: str) -> VocabularyLookupOutcome:
        normalized = normalize_lookup_word(word)
        if normalized is None:
            return VocabularyLookupOutcome(invalid_word=True)

        url = f"{self._base_url}/ms/v1/vocabulary/lookup"
        headers = {
            "Accept": "application/json",
            "Authorization": f"Bearer {bearer_token}",
        }

        for attempt in range(2):
            try:
                if self._external_client is not None:
                    resp = await self._external_client.get(
                        url,
                        params={"word": normalized},
                        headers=headers,
                        timeout=self.TIMEOUT_SECONDS,
                    )
                else:
                    async with httpx.AsyncClient(timeout=self.TIMEOUT_SECONDS) as client:
                        resp = await client.get(
                            url,
                            params={"word": normalized},
                            headers=headers,
                        )
                break
            except httpx.TransportError:
                if attempt == 0:
                    continue
                return VocabularyLookupOutcome(unavailable=True)
            except Exception:
                return VocabularyLookupOutcome(unavailable=True)

        if resp.status_code == 200:
            try:
                data = resp.json()
                card = VocabularyCard(
                    card_id=UUID(str(data["cardId"])),
                    deck_id=UUID(str(data["deckId"])),
                    english_word=str(data["englishWord"]),
                    ipa=data.get("ipa"),
                    part_of_speech=data.get("partOfSpeech"),
                    vietnamese_meaning=str(data["vietnameseMeaning"]),
                    example_sentence_en=data.get("exampleSentenceEn"),
                    example_sentence_vi=data.get("exampleSentenceVi"),
                    toeic_tip=data.get("toeicTip"),
                    saved=bool(data.get("saved", False)),
                )
                return VocabularyLookupOutcome(card=card)
            except Exception:
                return VocabularyLookupOutcome(unavailable=True)

        if resp.status_code == 404:
            return VocabularyLookupOutcome(not_found=True)
        if resp.status_code == 400:
            return VocabularyLookupOutcome(invalid_word=True)
        if resp.status_code == 403:
            return VocabularyLookupOutcome(forbidden_non_learner=True)
        return VocabularyLookupOutcome(unavailable=True)
