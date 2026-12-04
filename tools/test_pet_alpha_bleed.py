import io
import unittest

from pet_alpha_bleed import bleed_rgba, read_frame


class AlphaBleedTest(unittest.TestCase):
    def test_transparent_edge_inherits_color_without_changing_alpha(self):
        frame = bytes([0, 0, 0, 0, 20, 80, 200, 128, 0, 0, 0, 0])
        result = bleed_rgba(frame, 3, 1)
        self.assertEqual(bytes(result), bytes([20, 80, 200, 0, 20, 80, 200, 128, 20, 80, 200, 0]))
        self.assertEqual(bytes(result[3::4]), frame[3::4])

    def test_growth_does_not_wrap_at_a_row_boundary(self):
        frame = bytes([0, 0, 0, 0, 0, 0, 0, 0, 10, 30, 90, 255] + [0] * 12)
        result = bleed_rgba(frame, 3, 2, radius=1)
        self.assertEqual(result[12:16], bytes(4))  # Next row, first column.
        self.assertEqual(result[20:24], bytes([10, 30, 90, 0]))

    def test_empty_and_opaque_frames_are_unchanged(self):
        for frame in (bytes(16), bytes([30, 60, 90, 255] * 4)):
            self.assertEqual(bleed_rgba(frame, 2, 2), frame)

    def test_short_reads_are_assembled_and_truncated_frames_rejected(self):
        class ShortStream(io.BytesIO):
            def read(self, size):
                return super().read(min(size, 2))
        self.assertEqual(read_frame(ShortStream(b"12345678"), 8), b"12345678")
        self.assertIsNone(read_frame(io.BytesIO(), 8))
        with self.assertRaises(ValueError):
            read_frame(ShortStream(b"123"), 8)


if __name__ == "__main__":
    unittest.main()
