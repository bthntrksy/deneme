from app.services.routing.geometry import encode_polyline


def test_encodes_reference_polyline():
    points = [(38.5, -120.2), (40.7, -120.95), (43.252, -126.453)]

    assert encode_polyline(points) == "_p~iF~ps|U_ulLnnqC_mqNvxq`@"


def test_empty_points_give_empty_string():
    assert encode_polyline([]) == ""
