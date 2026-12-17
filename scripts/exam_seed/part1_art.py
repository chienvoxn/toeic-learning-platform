"""Original SVG illustrations for the three demo exams (CC0-1.0)."""

INK = "#243748"
WOOD = "#956345"
SKIN = "#be8267"
BLUE = "#367d9e"
GREEN = "#438578"
CREAM = "#f7ecd5"


def box(x, y, w, h, fill, radius=3):
    return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{radius}" fill="{fill}" stroke="{INK}" stroke-width="2"/>'


def line(points, color=INK, width=3, fill="none"):
    coords = " ".join(f"{x},{y}" for x, y in points)
    return f'<polyline points="{coords}" fill="{fill}" stroke="{color}" stroke-width="{width}" stroke-linecap="round" stroke-linejoin="round"/>'


def circle(x, y, r, fill):
    return f'<circle cx="{x}" cy="{y}" r="{r}" fill="{fill}" stroke="{INK}" stroke-width="2"/>'


def person(x, y, hands, *, shirt=BLUE, toward=1, pose="standing", hair=False):
    """Place hips at x,y and direct each arm to its illustrated contact point."""
    feet = {"standing": [(x - 8, y + 65), (x + 20, y + 64)],
            "seated": [(x + 42, y + 48), (x + 32, y + 51)],
            "kneeling": [(x - 42, y + 24), (x + 23, y + 24)]}[pose]
    knees = {"standing": [(x - 8, y + 31), (x + 12, y + 31)],
             "seated": [(x + 35, y + 2), (x + 25, y + 8)],
             "kneeling": [(x - 13, y + 20), (x + 30, y + 18)]}[pose]
    legs = "".join(line([(x, y), knee, foot], INK, 13) +
                   line([foot, (foot[0] + 9, foot[1])], "#111c25", 7)
                   for knee, foot in zip(knees, feet))
    head_x = x + toward * 5
    head_y = y - 66
    arms = ""
    for offset, hand in zip((-10, 10), hands):
        shoulder = (x + offset, y - 42)
        elbow = ((shoulder[0] + hand[0]) // 2, (shoulder[1] + hand[1]) // 2 + 9)
        arms += line([shoulder, elbow], shirt, 11) + line([elbow, hand], SKIN, 8)
    return (legs + box(x - 16, y - 51, 32, 51, shirt, 12)
            + (box(head_x - 13, head_y - 12, 24, 35, INK, 10) if hair else "")
            + circle(head_x, head_y, 13, SKIN)
            + line([(head_x - 10, head_y - 8), (head_x + 8, head_y - 11)], INK, 7)
            + circle(head_x + toward * 7, head_y, 1, INK) + arms)


def desk(x, y, w, h=53):
    return box(x + 6, y + 7, w - 12, h, WOOD) + box(x, y, w, 10, "#c5956c")


def chair(x, y, color=BLUE):
    return (line([(x, y), (x, y + 41), (x - 4, y + 59)], width=4)
            + line([(x + 24, y + 35), (x + 29, y + 59)], width=4)
            + box(x - 4, y, 26, 26, color, 5) + box(x - 3, y + 32, 33, 7, color))


def case(x, y, color=INK):
    return box(x + 8, y - 6, 13, 9, CREAM) + box(x, y, 29, 40, color, 5)


def paper(x, y, w=27):
    return box(x, y, w, 8, "#fff9ed", 1) + line([(x + 4, y + 3), (x + w - 4, y + 3)], "#758c98", 1)


def door(x, y, w, h, color):
    return box(x, y, w, h, color, 1) + circle(x + w - 9, y + h // 2, 2, CREAM)


def lectern(x, y):
    return box(x + 14, y + 12, 23, 45, WOOD) + box(x, y, 50, 12, "#b4815a")


def office(number):
    if number == 1:
        return (door(492, 109, 67, 179, "#b2bbb6")
                + person(325, 236, [(307, 218), (344, 218)], shirt=GREEN)
                + desk(229, 218, 287, 94)
                + box(445, 173, 50, 33, INK) + box(453, 179, 34, 20, BLUE)
                + box(466, 206, 7, 11, INK)
                + box(251, 207, 42, 12, CREAM, 2)
                + box(256, 202, 36, 12, "#eec772", 2)
                + person(193, 248, [(220, 227), (257, 205)], hair=True)
                + box(269, 204, 8, 7, BLUE, 1) + line([(280, 208), (288, 208)], width=2))
    if number == 2:
        return (box(102, 82, 158, 126, "#a9cfda") + line([(180, 84), (180, 207)])
                + box(100, 80, 162, 79, "#ddbd86") + line([(255, 151), (278, 191)], width=3)
                + line([(103, 153), (258, 153)], WOOD, 4)
                + box(367, 97, 162, 83, "#f6faf8") + chair(451, 206)
                + person(465, 253, [(430, 225), (441, 225)], toward=-1, pose="seated")
                + desk(365, 228, 115) + box(424, 220, 25, 8, GREEN)
                + person(306, 236, [(278, 191), (323, 228)], toward=-1, shirt=GREEN))
    if number == 3:
        mugs = ""
        for x, color in [(186, BLUE), (228, GREEN), (270, "#c67953")]:
            mugs += (line([(x + 7, 138), (x + 7, 150)], width=2)
                     + circle(x + 9, 155, 7, CREAM) + box(x - 12, 149, 19, 24, color, 5))
        return (desk(88, 224, 449, 91) + door(111, 243, 88, 65, "#c59268")
                + door(202, 243, 88, 65, "#c59268") + box(145, 127, 157, 11, WOOD)
                + mugs + box(362, 170, 105, 54, "#8fa3ae") + box(370, 177, 76, 40, INK)
                + line([(456, 180), (456, 210)], width=2) + box(302, 218, 54, 6, "#a1b5b7"))
    if number == 4:
        return (desk(426, 183, 101) + box(447, 153, 60, 29, "#8398a6")
                + box(452, 171, 51, 7, INK) + chair(157, 213)
                + person(178, 260, [(215, 222), (207, 226)], pose="seated", hair=True)
                + desk(202, 233, 229, 66) + paper(259, 221, 68)
                + person(376, 239, [(315, 227), (388, 237)], toward=-1, shirt=GREEN))
    if number == 5:
        stacks = "".join(chair(x + 3 * i, 230 - 8 * i, GREEN) for x in (169, 260) for i in range(3, -1, -1))
        return (line([(70, 267), (505, 267)], "#9bada9", 4)
                + stacks + lectern(434, 210) + line([(402, 167), (402, 274)], width=5)
                + box(385, 143, 35, 26, "#e7bd77") + box(389, 270, 27, 5, INK))
    return (line([(144, 197), (144, 321)], WOOD, 10)
            + line([(486, 197), (486, 321)], WOOD, 10)
            + box(122, 181, 389, 18, "#c5956c")
            + box(325, 299, 51, 22, "#a9adab") + circle(351, 309, 6, INK)
            + case(395, 278) + line([(345, 308), (331, 320), (308, 323), (296, 314), (286, 314)], INK, 4)
            + person(268, 300, [(298, 315), (343, 308)], pose="kneeling", shirt=GREEN)
            + box(341, 304, 12, 9, BLUE, 1))


def shelf(x, y, w):
    items = "".join(box(x + 12 + i * 28, y + row * 42, 17, 24,
                        (GREEN, "#c59157", BLUE)[(i + row) % 3])
                    for row in range(3) for i in range((w - 12) // 28))
    return box(x, y - 8, w, 133, "#8c9e9e") + items + "".join(
        box(x, y + 25 + row * 42, w, 6, WOOD) for row in range(3))


def carton(x, y, w=47, h=36):
    return box(x, y, w, h, "#bc8753") + box(x + w // 2 - 4, y, 8, h, "#e8ba76", 0)


def retail(number):
    if number == 1:
        return (shelf(332, 102, 222) + person(376, 240, [(320, 230), (286, 171)], toward=-1, shirt=GREEN)
                + desk(222, 223, 260, 80) + carton(257, 176, 64, 47)
                + line([(271, 206), (292, 203), (287, 169), (268, 167), (271, 206)],
                       INK, 2, CREAM)
                + line([(271, 175), (283, 177)], "#758c98", 2)
                + line([(273, 181), (285, 183)], "#758c98", 2)
                + line([(362, 191), (332, 180)], GREEN, 11)
                + line([(332, 180), (287, 169)], SKIN, 8)
                + person(175, 244, [(155, 243), (197, 240)], hair=True))
    if number == 2:
        trucks = ""
        for x in (155, 247, 339):
            trucks += (line([(x, 278), (x, 174), (x + 29, 167), (x + 29, 271)], BLUE, 6)
                       + line([(x, 241), (x + 28, 233)], BLUE, 4)
                       + line([(x - 8, 280), (x + 30, 271), (x + 48, 289), (x + 9, 298)], INK, 3, GREEN)
                       + circle(x, 281, 8, INK) + circle(x + 28, 274, 8, INK))
        return (box(393, 83, 147, 192, "#84999e")
                + "".join(line([(397, y), (537, y)], "#586f76", 2) for y in range(95, 272, 14))
                + trucks)
    if number == 3:
        return (desk(233, 226, 300, 86) + box(453, 195, 65, 31, GREEN)
                + box(474, 188, 20, 9, INK)
                + circle(323, 217, 15, "#abbec4") + circle(323, 217, 9, WOOD)
                + circle(367, 219, 8, "#abbec4") + circle(388, 219, 8, "#abbec4")
                + line([(300, 216), (300, 187), (351, 187), (351, 215), (339, 215)], "#526f79", 6)
                + line([(300, 216), (308, 216)], "#526f79", 6)
                + box(316, 180, 20, 14, CREAM)
                + person(232, 244, [(318, 185), (295, 219)]))
    if number == 4:
        return (shelf(289, 131, 255) + box(289, 243, 255, 9, WOOD)
                + person(222, 278, [(311, 229), (273, 247)], pose="kneeling", shirt=GREEN)
                + box(306, 213, 25, 30, "#cb744a", 7) + box(307, 209, 23, 8, "#efd99c")
                + box(309, 223, 19, 10, CREAM, 1))
    if number == 5:
        lockers = box(13, 0, 640, 256, "#b9d8db") + box(112, 100, 256, 209, "#517b84")
        for row in range(4):
            for col in range(5):
                x, y = 122 + 48 * col, 111 + 48 * row
                if (row, col) == (1, 3):
                    lockers += box(x, y, 44, 44, INK) + line(
                        [(x + 43, y), (x + 70, y - 17), (x + 70, y + 31), (x + 43, y + 44),
                         (x + 43, y)], INK, 3, "#ddbb71") + circle(x + 64, y + 10, 3, CREAM)
                else:
                    lockers += door(x, y, 44, 44, "#6c969d")
        return (lockers + circle(420, 292, 23, "none") + circle(519, 292, 23, "none")
                + line([(420, 292), (463, 291), (448, 247), (420, 292), (500, 254),
                        (463, 291), (500, 254), (519, 292), (495, 240), (510, 238)], BLUE, 4)
                + line([(436, 247), (455, 247)], width=5))
    return (box(443, 225, 86, 51, "#c18b45") + box(451, 174, 54, 52, "none")
            + box(521, 200, 10, 83, INK) + line([(530, 280), (566, 280)], width=6)
            + circle(461, 277, 12, INK) + circle(514, 277, 12, INK)
            + box(222, 297, 179, 12, WOOD)
            + carton(235, 252, 74, 44) + carton(309, 252, 74, 44)
            + carton(254, 209, 65, 43) + carton(319, 209, 54, 43)
            + line([(224, 250), (377, 221), (398, 273), (239, 290), (224, 250)],
                   "#eaf8fa", 3, "#a5d0d9")
            + person(175, 255, [(230, 251), (240, 278)], shirt=GREEN)
            + person(429, 252, [(379, 223), (394, 272)], toward=-1))


def hotel(number):
    if number == 1:
        return (person(340, 221, [(320, 197), (271, 201)], toward=-1, shirt=GREEN)
                + desk(243, 220, 271, 81) + person(166, 239, [(211, 226), (260, 204)], hair=True)
                + box(253, 194, 29, 13, "#efc368", 2) + line([(261, 198), (274, 198)], width=2)
                + case(100, 274, BLUE))
    if number == 2:
        return (lectern(298, 111) + "".join(
            chair(165 + column * 66, 169 + row * 62, GREEN)
            for row in range(3) for column in range(5)))
    if number == 3:
        return (box(386, 165, 119, 61, "#8fa5ad") + line([(393, 178), (495, 178)], width=4)
                + desk(224, 225, 283, 78) + box(282, 213, 93, 13, WOOD)
                + circle(339, 213, 11, "#eac04e") + circle(355, 217, 7, "#ebd378")
                + box(416, 207, 44, 18, BLUE, 8)
                + person(236, 230, [(337, 211), (310, 194)], shirt="#d8e6e7")
                + box(225, 141, 32, 15, "#f3f3e9", 6)
                + line([(305, 192), (318, 197)], INK, 6)
                + line([(316, 196), (350, 207), (339, 212), (316, 200), (316, 196)],
                       "#5a7183", 2, "#eef6f8"))
    if number == 4:
        return (box(154, 145, 284, 127, "#91bbc8", 18)
                + box(167, 155, 103, 56, "#638b9e", 5)
                + box(304, 153, 126, 107, INK, 8) + box(292, 130, 145, 18, "#91bbc8")
                + line([(307, 151), (299, 135)], width=4) + line([(422, 150), (429, 134)], width=4)
                + circle(206, 266, 20, INK) + circle(394, 267, 20, INK)
                + case(353, 205, BLUE)
                + person(460, 241, [(371, 202), (381, 229)], toward=-1, shirt=GREEN)
                + person(538, 246, [(520, 238), (557, 241)], toward=-1, hair=True))
    if number == 5:
        grid = "".join(line([(x, 105), (x, 206)], "#b2c5c5", 1) for x in range(263, 479, 24))
        coast = [(267, 128), (293, 118), (322, 130), (341, 113), (382, 120),
                 (415, 138), (402, 155), (374, 150), (360, 164), (333, 181),
                 (307, 161), (282, 170), (267, 128)]
        return (box(250, 100, 235, 111, "#d3eceb") + grid + line(coast, GREEN, 2, "#90b284")
                + line([(297, 131), (325, 149), (359, 143), (380, 152)], WOOD, 2)
                + person(227, 234, [(358, 143), (243, 229)], shirt=GREEN)
                + chair(447, 228) + person(467, 269, [(438, 259), (457, 266)],
                                           pose="seated", toward=-1, hair=True))
    return (chair(404, 177) + person(419, 218, [(396, 222), (412, 223)], toward=-1,
                                    pose="seated", shirt=GREEN)
            + desk(240, 226, 277, 72) + paper(277, 219, 51)
            + person(194, 247, [(263, 229), (302, 214)], hair=True)
            + line([(296, 208), (308, 222)], INK, 4)
            + line([(309, 223), (318, 223), (315, 225), (324, 225)], BLUE, 2))


SCENES = {"demo-01-office-hr": office, "demo-02-retail-logistics": retail,
          "demo-03-hotel-travel": hotel}


def illustration(slug, ref, revision=1):
    number = int(ref.removeprefix("p1-g").removesuffix("-image.png"))
    if number not in range(1, 7):
        raise ValueError(f"Unknown Part 1 illustration: {ref}")
    scene = SCENES[slug](number)
    floor = "".join(line([(300 + n * 22, 256), (300 + n * 91, 400)], "#bac7c6", 1)
                    for n in range(-4, 5))
    # Keep hands, feet and context in frame while giving the action more space.
    framing = {
        "demo-01-office-hr": [(108, 80, 459), (86, 45, 458), (58, 55, 504),
                              (102, 63, 444), (118, 58, 408), (96, 78, 444)],
        "demo-02-retail-logistics": [(109, 55, 456), (112, 38, 444), (145, 76, 408),
                                     (137, 59, 432), (96, 55, 456), (104, 74, 474)],
        "demo-03-hotel-travel": [(85, 58, 462), (120, 64, 438), (170, 77, 396),
                                (128, 55, 456), (163, 64, 408), (136, 68, 408)],
    }
    x, y, width = framing[slug][number - 1] if revision > 1 else (0, 0, 600)
    view = f"{x} {y} {width} {width * 2 / 3:g}"
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="1200" height="800" viewBox="{view}">'
            '<rect width="600" height="400" fill="#e8e4d9"/>'
            '<polygon points="0,0 54,0 54,255 0,284" fill="#c5d3d1"/>'
            '<polygon points="600,0 555,0 555,255 600,284" fill="#cad8d6"/>'
            '<polygon points="0,284 54,255 555,255 600,284 600,400 0,400" fill="#d8e1dd"/>'
            + floor + scene + '</svg>')
