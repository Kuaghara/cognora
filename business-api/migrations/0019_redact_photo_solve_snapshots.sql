-- Remove temporary AI-derived solution content from completed PhotoSolve
-- idempotency snapshots. Replays restore the temporary answer from ai-redis.
UPDATE idempotency_keys
SET response_snapshot = JSON_OBJECT(
    'version', 2,
    'mode', 'SOLVE',
    'problemRecordId', JSON_UNQUOTE(COALESCE(
        JSON_EXTRACT(response_snapshot, '$.ProblemRecordID'),
        JSON_EXTRACT(response_snapshot, '$.problemRecordId')
    )),
    'judgeSessionId', JSON_UNQUOTE(COALESCE(
        JSON_EXTRACT(response_snapshot, '$.JudgeSessionID'),
        JSON_EXTRACT(response_snapshot, '$.judgeSessionId')
    )),
    'questionText', JSON_UNQUOTE(COALESCE(
        JSON_EXTRACT(response_snapshot, '$.QuestionText'),
        JSON_EXTRACT(response_snapshot, '$.questionText')
    )),
    'expiresAt', JSON_UNQUOTE(COALESCE(
        JSON_EXTRACT(response_snapshot, '$.ExpiresAt'),
        JSON_EXTRACT(response_snapshot, '$.expiresAt')
    )),
    'resultSource', JSON_UNQUOTE(COALESCE(
        JSON_EXTRACT(response_snapshot, '$.ResultSource'),
        JSON_EXTRACT(response_snapshot, '$.resultSource')
    ))
)
WHERE path = '/api/analyze/photo/question'
  AND response_snapshot IS NOT NULL
  AND JSON_VALID(response_snapshot)
  AND UPPER(COALESCE(
      JSON_UNQUOTE(JSON_EXTRACT(response_snapshot, '$.Mode')),
      JSON_UNQUOTE(JSON_EXTRACT(response_snapshot, '$.mode')),
      ''
  )) = 'SOLVE'
  AND COALESCE(
      JSON_EXTRACT(response_snapshot, '$.ProblemRecordID'),
      JSON_EXTRACT(response_snapshot, '$.problemRecordId')
  ) IS NOT NULL
  AND COALESCE(
      JSON_EXTRACT(response_snapshot, '$.JudgeSessionID'),
      JSON_EXTRACT(response_snapshot, '$.judgeSessionId')
  ) IS NOT NULL
  AND COALESCE(
      JSON_EXTRACT(response_snapshot, '$.QuestionText'),
      JSON_EXTRACT(response_snapshot, '$.questionText')
  ) IS NOT NULL
  AND COALESCE(
      JSON_EXTRACT(response_snapshot, '$.ExpiresAt'),
      JSON_EXTRACT(response_snapshot, '$.expiresAt')
  ) IS NOT NULL
  AND COALESCE(
      JSON_EXTRACT(response_snapshot, '$.ResultSource'),
      JSON_EXTRACT(response_snapshot, '$.resultSource')
  ) IS NOT NULL;