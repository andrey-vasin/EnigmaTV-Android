"""Generate a playlist with public Mux and Apple test streams and today's guide for emulator testing.
Run python make.py FOLDER then python -m http.server 8099 inside it (http://10.0.2.2:8099/test.m3u on emulator)."""
import sys, os, time, gzip, random
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
A = 'https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8'
M = 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8'
chs = [('Первый канал HD','Эфирные'),('Россия 1','Эфирные'),('НТВ','Эфирные'),('Пятый канал','Эфирные'),('Культура','Эфирные'),('ТНТ','Эфирные'),
       ('Матч ТВ','Спорт'),('Матч Футбол 1','Спорт'),('Бокс ТВ','Спорт'),('Кино ТВ','Кино'),('Дом кино','Кино'),('Мир сериала','Кино'),
       ('Моя планета','Познавательные'),('Наука','Познавательные'),('История','Познавательные'),('Карусель','Детские'),('Мульт','Детские'),
       ('Муз ТВ','Музыка'),('Шансон ТВ','Музыка'),('Euronews','Новости'),('РБК','Новости')] + [('Тестовый канал %d' % i, 'Разное') for i in range(1, 40)]
T = ['Новости','Утренняя программа','Документальный фильм','Время','Художественный фильм «Большое путешествие на север»','Вечернее шоу','Погода','Концерт','Сериал «Следствие», 12-я серия','Футбол. Прямая трансляция']
D = 'Описание передачи для проверки. Длинный текст, который должен переноситься по словам и не вылезать за края окна скина. ' * 3
with open(os.path.join(out, 'test.m3u'), 'w', encoding='utf-8') as f:
    f.write('#EXTM3U url-tvg="http://10.0.2.2:8099/epg.xml.gz"\n')
    for i, (n, g) in enumerate(chs):
        f.write('#EXTINF:-1 group-title="%s" tvg-logo="http://10.0.2.2:8099/logo%d.png"%s,%s\n%s\n' % (g, i % 4, ' catchup="shift" catchup-days="3"' if i < 5 else '', n, M if i % 2 else A))
random.seed(1); t0 = int(time.time()) // 86400 * 86400 - 2 * 86400
with gzip.open(os.path.join(out, 'epg.xml.gz'), 'wt', encoding='utf-8') as f:
    f.write('<?xml version="1.0" encoding="utf-8"?>\n<tv>\n')
    for i, (n, g) in enumerate(chs[:30]): f.write('<channel id="c%d"><display-name>%s</display-name></channel>\n' % (i, n.replace(' HD', '')))
    z = lambda t: time.strftime('%Y%m%d%H%M%S +0000', time.gmtime(t))
    for i in range(30):
        t = t0
        while t < t0 + 5 * 86400:
            e = t + random.choice([15, 30, 45, 60, 90]) * 60
            f.write('<programme start="%s" stop="%s" channel="c%d"><title>%s</title><desc>%s</desc></programme>\n' % (z(t), z(e), i, random.choice(T), D)); t = e
    f.write('</tv>\n')
