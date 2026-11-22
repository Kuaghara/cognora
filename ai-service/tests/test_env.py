from app.util.env import resolve_optional_environment_reference


def test_optional_environment_reference_supports_literal_and_environment_values() -> None:
    assert resolve_optional_environment_reference(None) is None
    assert resolve_optional_environment_reference("") is None
    assert resolve_optional_environment_reference("/models/SenseVoiceSmall") == (
        "/models/SenseVoiceSmall"
    )
    assert (
        resolve_optional_environment_reference(
            "${SENSEVOICE_MODEL_PATH}",
            environ={"SENSEVOICE_MODEL_PATH": "D:/models/SenseVoiceSmall"},
        )
        == "D:/models/SenseVoiceSmall"
    )
    assert (
        resolve_optional_environment_reference(
            "${SENSEVOICE_MODEL_PATH}",
            environ={},
        )
        is None
    )
