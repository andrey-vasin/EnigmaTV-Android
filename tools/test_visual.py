"""Run with python -m unittest discover -s tools -p test_visual.py."""
from contextlib import redirect_stdout
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from PIL import Image, ImageDraw

import visual


def box(label, full=None, top=10):
    return [12, top, 210, top+30, label, full or label]


class VisualTests(unittest.TestCase):
    def test_inventory(self):
        full, quick = list(visual.expected(True)), list(visual.expected(False))
        self.assertEqual(len(full), 46*(7*19+4*4))
        self.assertEqual(len(set(full)), len(full))
        self.assertEqual(len(set(quick)), 219)
        self.assertTrue(set(quick) < set(full))
        self.assertEqual({scale for _,scale,_ in full}, set(range(70,131,10)))

    def test_all_variants_at_every_scale(self):
        full = set(visual.expected(True))
        for skin, scale in {(s,z) for s,z,_ in full}:
            for page in ("none","normal","list","backdrop","preview","motion",
                         "live","listEnd","detail","detailEnd","guide","guideEnd","archive","paused","seek"):
                self.assertIn((skin,scale,page),full)

    def test_text_bounds_and_truncation(self):
        boxes = [box("Катего", "Категории"), box("Эфир", top=1200)]
        self.assertEqual(len(visual.check_text(boxes)), 2)
        self.assertFalse(visual.check_text([box("Длинное…", "Длинное название")]))

    def test_cross_layer_overlap_is_allowed_only_between_windows(self):
        for page, first in [("move1","1   Переместить"), ("groups0","Выбор категории"),
                            ("actions","▲")]:
            with self.subTest(page=page):
                boxes = [box("Список каналов"),box(first),box("Подпись",top=50)]
                self.assertFalse(visual.check_text(boxes,page))
                boxes.append(box("Другая подпись",top=51))
                self.assertEqual(len(visual.check_text(boxes,page)),1)
        self.assertTrue(visual.check_text([box("Список каналов"),box("Категории")],"remote2"))

    def test_pixel_threshold_and_color(self):
        a = Image.new("RGB",(80,80),"black")
        b = a.copy()
        self.assertIsNone(visual.compare(a,b))
        ImageDraw.Draw(b).rectangle((5,5,14,14),fill="blue")
        self.assertIsNone(visual.compare(a,b))
        b.putpixel((15,15),(0,0,255))
        self.assertEqual(visual.compare(a,b)[1],(5,5,16,16))
        self.assertIsNotNone(visual.compare(a,b.resize((81,80))))


class ReportTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dest = Path(tmp.name)
        self.raw = self.dest/"raw"
        self.raw.mkdir()
        self.file = self.raw/"frame0.jpg"
        self.record = dict(skin="Example",scale=100,page="list",issues=[],
                           boxes=[box("Список")],file=self.file.name,
                           video={"live":False,"box":[0,0,1920,1080],"kind":"за списком","visible":50})
        (self.raw/"done").write_text("1")
        self.image = Image.new("RGB",(1920,1080),"black")
        ImageDraw.Draw(self.image).rectangle((0,0,900,900),fill="white")
        self.image.save(self.file)

    def verify(self, code, entries=None):
        data = entries if entries is not None else [self.record]
        (self.raw/"frames.jsonl").write_text("\n".join(map(json.dumps,data)),encoding="utf-8")
        with patch.object(visual,"expected",return_value=[("Example",100,"list")]), \
                patch.object(visual,"BASE",self.dest/"approved"), redirect_stdout(io.StringIO()):
            self.assertEqual(visual.inspect(self.raw,self.dest,False),code)
        self.assertNotIn("/*DATA*/",(self.dest/"index.html").read_text("utf-8"))
        return json.loads((self.dest/"results.json").read_text("utf-8"))["rows"][0]

    def test_premiere_footer_reserves_two_lines_for_a_wide_logo(self):
        self.record.update(skin="Premiere",page="live",icons=[[76,790,129,812]])
        self.record["video"]["live"]=True
        row=dict(issues=[],warnings=[])
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])
        self.record["icons"]=[[76,822,236,890]]
        row=dict(issues=[],warnings=[])
        visual.screen_checks(self.record,row,{}, {})
        self.assertFalse(row["issues"])

    def test_short_channel_name_and_missing_guide_description(self):
        self.record["boxes"]=[box("Первый…","Первый канал")]
        row=dict(issues=[],warnings=[])
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])
        self.record["page"]="guideEnd"
        row=dict(issues=[],warnings=[])
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])

    def test_logo_must_not_cover_title(self):
        self.record["icons"] = [[13,10,40,36]]
        row=self.verify(0)
        self.assertTrue(row["warnings"] and row["marked"])
        self.record["icons"] = [[242,12,272,46]]
        self.assertFalse(self.verify(0)["warnings"])

    def test_info_bar_requires_decoded_surface(self):
        row = dict(issues=[],warnings=[])
        self.record["page"] = "live"
        visual.screen_checks(self.record,row,{}, {})
        self.assertIn("Нет видеокадра с поверхности плеера",row["issues"])

    def test_live_pair_must_come_from_surface(self):
        row = dict(issues=[],warnings=[])
        self.record["page"] = "motion"
        visual.screen_checks(self.record,row,{}, {})
        self.assertEqual(len(row["issues"]),2)
        row["issues"]=[]
        self.record["video"].update(live=True, changed=17)
        visual.screen_checks(self.record,row,{}, {})
        self.assertFalse(row["issues"])
        self.record["video"].update(changed=0)
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])

    def test_hidden_and_clipped_video(self):
        self.record["video"].update(box=[1281,7,1923,368],kind="в окне")
        self.record["issues"]=["Видео за краем экрана"]
        row=self.verify(1)
        self.assertTrue(row["marked"])
        row=dict(issues=[],warnings=[])
        self.record.update(page="motion",video=dict(live=True,kind="закрыт",changed=0))
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["warnings"])

    def test_equal_logo_modes_require_review(self):
        self.record.update(icons=[[300,20,360,50],[300,60,360,90]])
        row=dict(issues=[],warnings=[])
        frames={("Example",100,"normal"):self.record}
        visual.screen_checks(self.record,row,{},frames)
        self.assertTrue(row["warnings"])
        self.assertEqual(row["widest"],60)

    def test_turning_video_shrink_off(self):
        row = dict(issues=[],warnings=[])
        self.record["page"]="backdrop"
        self.record["video"]["kind"]="в окне"
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])

    def test_list_hiding_fullscreen_video_is_flagged_separately(self):
        row = dict(issues=[],warnings=[])
        self.record["page"]="backdrop"
        self.record["video"]["kind"]="закрыт"
        visual.screen_checks(self.record,row,{}, {})
        self.assertIn("Список закрывает видео в режиме «Не уменьшать видео»",row["issues"])

    def test_last_line_must_be_drawn(self):
        row = dict(issues=[],warnings=[])
        self.record.update(page="detailEnd",boxes=[box("Начало","Начало … ФИНИШ")])
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])
        row["issues"]=[]
        self.record["boxes"]=[box("ФИНИШ")]
        visual.screen_checks(self.record,row,{}, {})
        self.assertFalse(row["issues"])
        self.record.update(page="listEnd",scroll=[[100,106,False]])
        visual.screen_checks(self.record,row,{}, {})
        self.assertTrue(row["issues"])
        row["issues"]=[]
        self.record.update(scroll=[[106,106,True]])
        visual.screen_checks(self.record,row,{}, {})
        self.assertFalse(row["issues"])

    def test_missing_corrupt_or_duplicate_is_incomplete(self):
        self.verify(2,[])
        self.verify(2,[self.record]*2)
        self.file.write_bytes(b"corrupt")
        self.verify(2)
        self.file.unlink()
        self.verify(2)

    def test_blank_or_broken_action_fails(self):
        self.record["issues"] = ["Не открывается"]
        self.verify(1)
        self.record["issues"] = []
        Image.new("RGB",self.image.size,"black").save(self.file)
        self.verify(1)

    def test_reference_is_explicit_and_never_changed_on_failure(self):
        self.assertFalse(self.verify(0)["ref"])
        ref = self.dest/"approved/Example/100-list.jpg"
        ref.parent.mkdir(parents=True)
        reference = self.file.read_bytes()
        ref.write_bytes(reference)
        self.assertTrue(self.verify(0)["ref"])
        ImageDraw.Draw(self.image).rectangle((880,270,920,310),fill="red")
        self.image.save(self.file)
        row = self.verify(1)
        self.assertTrue(row["marked"] and (self.dest/row["marked"]).is_file())
        self.assertEqual(ref.read_bytes(),reference)


if __name__ == "__main__":
    unittest.main()
