"""Construit docs/pdf/NovaProfil - Documentation complete.pdf depuis documentation.md et les sources.

Usage : python docs/build_doc.py     (pandoc et Chromium 131 ou plus récent ; NOVA_BROWSER pour choisir le navigateur)
"""
import colorsys
import html
import os
import re
import shutil
import subprocess
import tempfile
from datetime import date
from pathlib import Path

DOCS = Path(__file__).resolve().parent
ROOT = DOCS.parent
RES = ROOT / 'src/main/resources'
JAVA = ROOT / 'src/main/java/fr/novadev/novaprofil'
OUT = DOCS / 'pdf/NovaProfil - Documentation complete.pdf'
BROWSER = os.environ.get('NOVA_BROWSER') or shutil.which('chrome') or shutil.which('chromium') \
    or str(Path.home() / 'scoop/apps/chromium/current/chrome.exe')


def read(path):
    return path.read_text(encoding='utf-8')


VERSION = re.search(r'<artifactId>NovaProfil</artifactId>\s*<version>(.+?)</version>', read(ROOT / 'pom.xml')).group(1)

# Rôle des clés qui n'ont pas de commentaire dans les fichiers livrés.
ROLES = {
    'storage.host': 'Adresse de la base MySQL ou MariaDB.',
    'storage.port': 'Port de la base.',
    'storage.database': 'Nom de la base, à créer avant le premier démarrage.',
    'storage.username': 'Utilisateur de la base.',
    'storage.password': 'Mot de passe de la base.',
    'storage.autosave-seconds': 'Temps entre deux sauvegardes automatiques (30 au minimum).',
    'redis.enabled': 'Active Redis.',
    'redis.host': 'Adresse de Redis.',
    'redis.port': 'Port de Redis.',
    'redis.password': 'Mot de passe de Redis, vide s\'il n\'y en a pas.',
    'redis.channel': 'Canal des messages, le même sur tous les serveurs du réseau.',
    'profiles.switch-cooldown-seconds': 'Attente entre deux changements de profil. 0 = aucune.',
    'name.pattern': 'Expression régulière que doit respecter un nom choisi par le joueur.',
    'name.random': 'Noms tirés au hasard. Un nom déjà pris reçoit un numéro (Nova2).',
    'restrictions.allow-same-account-on-island': 'Autorise deux profils d\'un même compte sur la même île.',
    'restrictions.allow-self-invitation': 'Autorise un joueur à inviter un autre de ses profils.',
    'data.statistics': 'Sépare les statistiques Minecraft (temps de jeu, blocs minés, monstres tués...).',
    'deletion.retention-days': 'Durée de conservation d\'un profil supprimé avant qu\'il puisse être purgé.',
    'deletion.automatic-purge': 'Lance la purge à chaque démarrage du serveur.',
    'logs.retention-days': 'Âge à partir duquel la purge efface les lignes du journal.',
    'menu.title': 'Titre du menu des profils.',
    'menu.size': 'Nombre de cases : un multiple de 9, 54 au maximum.',
    'menu.active': 'Le profil en cours.',
    'menu.profile': 'Un autre profil du joueur.',
    'menu.overflow': 'Un profil auquel le grade du joueur ne donne plus accès.',
    'menu.available': 'Un emplacement libre.',
    'menu.locked': 'Un emplacement que le joueur n\'a pas débloqué.',
    'menu.confirm-create-title': 'Titre de la confirmation de création.',
    'menu.confirm-delete-title': 'Titre de la confirmation de suppression.',
    'menu.confirm-create': 'Bouton qui confirme la création.',
    'menu.confirm-delete': 'Bouton qui confirme la suppression.',
    'menu.cancel': 'Bouton Annuler de tous les menus.',
}
MODE_ROLES = {
    'name': 'Nom affiché.',
    'tag': 'Texte court pour les placeholders et le nom affiché.',
    'item.slot': 'Emplacement dans le menu du choix de mode.',
    'item.material': 'Matériau de l\'icône.',
    'item.name': 'Nom de l\'icône.',
    'item.lore': 'Description de l\'icône.',
    'menu.create-title': 'Titre du choix à la création.',
    'menu.convert-title': 'Titre du choix au changement de mode.',
    'menu.cancel-slot': 'Emplacement du bouton Annuler.',
    'menu.confirm-convert-title': 'Titre de la confirmation.',
    'menu.confirm-convert.material': 'Matériau du bouton de confirmation.',
    'menu.confirm-convert.name': 'Nom du bouton de confirmation.',
    'menu.confirm-convert.lore': 'Description du bouton de confirmation.',
}
COMMANDS = {
    'list': 'Liste les profils d\'un joueur, supprimés compris : nom, identifiant, état, mode et dates.',
    'mode': 'Change le mode d\'un profil. Le joueur doit être connecté à ce serveur.',
    'purge': 'Compte les profils à purger ; avec <code>confirm</code>, efface définitivement leurs données.',
    'reload': 'Relit <code>config.yml</code> et <code>modes.yml</code>.',
}


def cell(text):
    return html.escape(text, quote=False)


def code(text):
    return '<code>%s</code>' % cell(text)


def table(head, rows, cls=''):
    """Les cellules sont déjà en HTML."""
    line = lambda tag, cells: '<tr>' + ''.join('<%s>%s</%s>' % (tag, c, tag) for c in cells) + '</tr>'
    return '<table class="%s"><thead>%s</thead><tbody>%s</tbody></table>' % (cls, line('th', head), ''.join(line('td', r) for r in rows))


def parse_yaml(path):
    """(chemin, valeur ou None pour une section, commentaire juste au-dessus) des YAML livrés, écrits sans liste en tirets."""
    entries, stack, comment = [], [], []
    for line in read(path).splitlines():
        text = line.strip()
        if not text:
            comment = []
        elif text.startswith('#'):
            comment.append(text.lstrip('# '))
        else:
            depth = (len(line) - len(line.lstrip())) // 2
            key, value = re.match(r'([\w-]+):\s*(.*)', text).groups()
            stack = stack[:depth] + [key]
            entries.append(('.'.join(stack), value or None, ' '.join(comment)))
            comment = []
    return entries


def text_value(value):
    """Texte d'une valeur YAML, sans ses apostrophes."""
    return value[1:-1].replace("''", "'") if value.startswith("'") else value


def config_tables(entries):
    used, parts, general = set(), [], []

    def role(key, note):
        if note:
            return cell(note)
        used.add(key)
        return cell(ROLES[key])

    sections = [k for k, v, _ in entries if v is None and '.' not in k and k not in ('menu', 'messages')]
    for key, value, note in entries:
        if '.' not in key and value is not None:
            general.append([code(key), code(value), cell(note)])
    parts.append('## Clés générales\n\n' + table(['Clé', 'Défaut', 'Rôle'], general, 'config'))
    for section in sections:
        note = next(n for k, _, n in entries if k == section)
        rows = [[code(k), code(v), role(k, n)] for k, v, n in entries if k.startswith(section + '.')]
        parts.append('## Section %s\n\n%s\n\n%s' % (section, cell(note), table(['Clé', 'Défaut', 'Rôle'], rows, 'config')))

    rows, items = [], {}
    for key, value, note in entries:
        if not key.startswith('menu.'):
            continue
        parent, last = key.rsplit('.', 1)
        if parent in items:
            items[parent][last] = value
        elif value is None:
            items[key] = {}
        else:
            rows.append([code(key), code(value), role(key, note)])
    looks = [[code(k), role(k, ''), code(i['material']), cell(text_value(i['name']))] for k, i in items.items()]
    parts.append('## Section menu\n\n' + table(['Clé', 'Défaut', 'Rôle'], rows, 'config')
                 + '\n\nChaque objet du menu a trois réglages : `material`, `name` et `lore`.\n\n'
                 + table(['Objet', 'Ce qu\'il montre', 'material', 'name'], looks, 'looks'))
    assert used == set(ROLES), 'rôles inutiles : %s' % (set(ROLES) - used)
    return '\n\n'.join(parts)


def mode_tables(entries):
    top = [[code(k), code(v), cell(n)] for k, v, n in entries if '.' not in k and v is not None]
    ids = [k.split('.')[1] for k, v, _ in entries if k.startswith('modes.') and k.count('.') == 1]
    values = {k: v for k, v, _ in entries}
    rows = []
    for key, value, note in entries:
        if key.startswith('modes.%s.' % ids[0]) and value is not None:
            short = key.split('.', 2)[2]
            rows.append([code(short)] + [code(values['modes.%s.%s' % (i, short)]) for i in ids] + [cell(note or MODE_ROLES[short])])
    menu = [[code(k), code(v), cell(n or MODE_ROLES[k])] for k, v, n in entries if k.startswith('menu.') and v is not None]
    return (table(['Clé', 'Défaut', 'Rôle'], top, 'config'), table(['Clé'] + ids + ['Rôle'], rows, 'modes'),
            table(['Clé', 'Défaut', 'Rôle'], menu, 'config'))


def message_table(entries):
    return table(['Clé', 'Texte'], [[code(k[9:]), cell(text_value(v))] for k, v, _ in entries if k.startswith('messages.')], 'messages')


def command_tables():
    plugin = read(RES / 'plugin.yml')
    text, aliases = re.search(r'  profile:\n    description: (.+)\n    aliases: \[(.+)]', plugin).groups()
    names = ', '.join(code('/' + a) for a in aliases.split(', '))
    rows = [[code('/profile') + '<br>' + names, cell(text), 'aucune']]
    admin = re.search(r'  novaprofil:\n.*\n    permission: (.+)', plugin).group(1)
    usages = re.search(r"usage: '/novaprofil (.+)'", plugin).group(1).split(' | ')
    assert [u.split()[0] for u in usages] == list(COMMANDS), usages
    for usage in usages:
        name = usage.split()[0]
        permission = code(admin) + (' et ' + code('novaprofil.purge') if name == 'purge' else '')
        rows.append([code('/novaprofil ' + usage), COMMANDS[name], permission])
    found = re.findall(r'^  (novaprofil[\w.]+):\n    description: (.+)\n    default: (.+)', plugin, re.M)
    defaults = {'op': 'opérateurs', 'false': 'personne'}
    perms = [[code(p), cell(d), defaults[v]] for p, d, v in found]
    slots, about = re.search(r'# (novaprofil\.slots\.<nombre>) : (.+)', plugin).groups()
    perms.append([code(slots), cell(about[0].upper() + about[1:]), 'personne'])
    return table(['Commande', 'Effet', 'Permission'], rows, 'commands'), table(['Permission', 'Effet', 'Par défaut'], perms, 'commands'), len(rows), len(perms)


def javadoc(text):
    text = re.sub(r'\s*\n\s*\*\s*', ' ', text)
    return re.sub(r'\{@(?:code|link) #?([^}(]*)[^}]*}', r'<code>\1</code>', cell(text.strip()))


def api_tables():
    source = read(JAVA / 'api/ProfileAPI.java').split('interface ProfileAPI', 1)[1]
    methods = re.findall(r'(?:/\*\*(.*?)\*/\s*)?\n    ([\w<>]+ \w+\([^)]*\));', source, re.S)
    rows = [[code(sig), javadoc(doc) or 'Vrai si les deux profils appartiennent au même compte.'] for doc, sig in methods]
    assert sum(not doc for doc, _ in methods) == 1, 'méthode sans documentation'
    events = re.findall(r'/\*\* ([^*]+?) \*/\s+([A-Z]+)[,\s]', read(JAVA / 'api/ProfileEvent.java'))
    assert len(events) == 5
    return table(['Méthode', 'Rôle'], rows, 'api'), table(['Type', 'Moment'], [[code(n), cell(d)] for d, n in events], 'messages')


def content():
    config, modes = parse_yaml(RES / 'config.yml'), parse_yaml(RES / 'modes.yml')
    commands, permissions, n_commands, n_permissions = command_tables()
    mode_top, mode_keys, mode_menu = mode_tables(modes)
    api, events = api_tables()
    parts = {'VERSION': VERSION, 'CONFIG': config_tables(config), 'MODES_TOP': mode_top, 'MODES_KEYS': mode_keys, 'MODES_MENU': mode_menu,
             'MESSAGES': message_table(config), 'MODE_MESSAGES': message_table(modes), 'COMMANDS': commands, 'PERMISSIONS': permissions,
             'API': api, 'EVENTS': events}
    text = re.sub(r'@([A-Z_]+)@', lambda m: parts[m.group(1)], read(DOCS / 'documentation.md'))
    assert '\u2014' not in text, 'tiret long interdit'
    body = subprocess.run(['pandoc', '-f', 'gfm', '-t', 'html', '--wrap=none', '--syntax-highlighting=none'],
                          input=text, capture_output=True, encoding='utf-8', check=True).stdout
    # Espace insécable devant la ponctuation double, sauf dans le code.
    chunks = re.split(r'(<pre.*?</pre>|<code.*?</code>)', body, flags=re.S)
    body = ''.join(c if i % 2 else re.sub(r'« ', '«\u00a0', re.sub(r' (?=[;:?!»])', '\u00a0', c)) for i, c in enumerate(chunks))
    return body, n_commands, n_permissions


CSS = """
:root { --blue: #0b3c7a; --green: #1f6f3d; --yellow: #c99700; --ink: #1b2230; --soft: #44506a; --line: rgba(20,30,60,.22); --fill: rgba(20,30,60,.07); }
@page { size: A4; margin: 24mm 18mm 20mm;
  @top-left { content: "NovaProfil - Documentation complete"; font: 8pt "Segoe UI"; color: #33405a; }
  @top-right { content: "Version VERSION"; font: 8pt "Segoe UI"; color: #33405a; }
  @bottom-center { content: counter(page); font: 9pt "Segoe UI"; color: #33405a; } }
@page cover { margin: 0; @top-left { content: none } @top-right { content: none } @bottom-center { content: none } }
* { box-sizing: border-box; -webkit-print-color-adjust: exact; print-color-adjust: exact; }
body { margin: 0; font: 10pt/1.52 "Segoe UI", "Segoe UI Symbol", sans-serif; color: var(--ink); }
.cover { page: cover; height: 297mm; position: relative; overflow: hidden; color: #eef3ff; text-align: center; break-after: page;
  background: linear-gradient(180deg, #14306f 0%, #0b1d4a 55%, #070f2a 100%); }
.plat { padding-top: 26mm; font-size: 8.5pt; letter-spacing: 4px; color: #aab9e0; }
.title { margin-top: 13mm; font-size: 54pt; font-weight: 700; line-height: 1.15; }
.sub { font-size: 16pt; color: #c9d4f2; }
.tiles { display: grid; grid-template-columns: repeat(6, 1fr); gap: 8mm 3mm; margin: 15mm 14mm 0; font-size: 8.4pt; font-weight: 600; }
.tiles i { display: block; width: 17mm; height: 17mm; margin: 0 auto 2mm; padding: 3mm; border-radius: 50%; }
.tiles svg { display: block; width: 11mm; height: 11mm; }
.pills { margin-top: 14mm; font-size: 8pt; color: #b9c7ee; }
.pills span { display: inline-block; margin: 1mm; padding: 1.2mm 3.4mm; border-radius: 4mm; background: #1c3268; }
.box { margin: 13mm auto 0; width: 92mm; padding: 5mm; border-radius: 3mm; background: #1c3268; }
.box b { font-size: 11pt; } .box div { font-size: 9pt; color: #b9c7ee; margin-top: 1mm; }
.bars { position: absolute; left: 0; right: 0; bottom: 0; height: 38mm; display: flex; align-items: flex-end; gap: 4mm; padding: 0 3mm; }
.bars i { flex: 1; border-radius: 1.5mm 1.5mm 0 0; }
.toc { break-after: page; }
.toc h2 { font-size: 20pt; margin: 0 0 5mm; }
.toc a { display: flex; align-items: baseline; text-decoration: none; font-size: 9pt; line-height: 1.32; padding-left: 9mm; color: var(--soft); }
.toc a.l1 { font-weight: 600; font-size: 10pt; padding-left: 0; margin-top: 1.6mm; color: var(--blue); break-after: avoid; }
.toc i { flex: 1; border-bottom: .6pt dotted #7a88a3; margin: 0 2mm; }
.toc b { font-weight: inherit; min-width: 6mm; text-align: right; }
h1, h2, h3 { break-after: avoid; line-height: 1.25; color: var(--blue); }
h1 { font-size: 20pt; margin: 12mm 0 4mm; padding-bottom: 2mm; border-bottom: 1.5pt solid var(--blue); }
main > h1:first-child { margin-top: 0; }
h2 { font-size: 13.5pt; margin: 7mm 0 2mm; }
h3 { font-size: 11pt; margin: 5mm 0 1.5mm; color: var(--green); }
h1 span, h2 span { margin-right: 2.5mm; }
a { color: var(--blue); }
p, li { orphans: 3; widows: 3; }
p { margin: 0 0 3mm; }
ul, ol { margin: 0 0 3.5mm; padding-left: 6mm; }
li { margin-bottom: 1mm; } li::marker { color: var(--blue); font-weight: 600; } li p { margin: 0; }
code { font: 8.7pt Consolas, monospace; background: var(--fill); padding: 0 1mm; border-radius: 1mm; overflow-wrap: anywhere; }
pre { background: var(--fill); padding: 3mm 4mm; margin: 0 0 4mm; border-radius: 1.5mm; break-inside: avoid; line-height: 1.4; white-space: pre-wrap; }
pre code { background: none; padding: 0; }
table { width: 100%; border-collapse: collapse; margin: 1mm 0 5mm; font-size: 9pt; line-height: 1.45; }
thead { display: table-header-group; }
th { text-align: left; font-weight: 600; background: var(--fill); border-bottom: 1.2pt solid var(--blue); padding: 1.6mm 2mm; }
td { border-bottom: .6pt solid var(--line); padding: 1.6mm 2mm; vertical-align: top; }
tr, table:not(:has(tbody tr:nth-child(9))) { break-inside: avoid; }
h1 + p, :is(p, ol):has(+ :is(table, pre, ul)) { break-after: avoid; }
table.config { table-layout: fixed; } table.config th:nth-child(1) { width: 55mm; } table.config th:nth-child(2) { width: 42mm; }
table.modes { table-layout: fixed; } table.modes th:nth-child(1) { width: 36mm; } table.modes th:nth-child(2) { width: 32mm; } table.modes th:nth-child(3) { width: 40mm; }
table.looks { table-layout: fixed; } table.looks th:nth-child(1) { width: 42mm; } table.looks th:nth-child(3) { width: 33mm; } table.looks th:nth-child(4) { width: 42mm; }
table.commands { table-layout: fixed; } table.commands th:nth-child(1) { width: 62mm; } table.commands th:nth-child(3) { width: 40mm; }
table.api { table-layout: fixed; } table.api th:nth-child(1) { width: 78mm; }
table.messages th:first-child { width: 42mm; }
blockquote { margin: 0 0 4mm; padding: 2mm 4mm; background: rgba(201,151,0,.16); border-radius: 1.5mm; break-inside: avoid; }
blockquote p { margin: 0; }
""".replace('VERSION', VERSION)

TILES = [
    ('Profils', '#5b7fd6', '<path d="M6.5 3 H14 L19.5 8.5 V21 H6.5 Z" fill="#fff"/><path d="M9.2 13 H16.8 M9.2 16.4 H16.8" stroke="#5b7fd6" stroke-width="1.6"/>'),
    ('Inventaires', '#b97a58', '<path d="M3.5 9.5 C3.5 5.5 20.5 5.5 20.5 9.5 V19 H3.5 Z" fill="none" stroke="#fff" stroke-width="2"/><path d="M3.5 12.5 H20.5" stroke="#fff" stroke-width="2"/><rect x="10" y="11" width="4" height="4.4" fill="#fff"/>'),
    ('Argent', '#7c63d6', '<circle cx="12" cy="12" r="8.6" fill="#f1c84b"/><circle cx="12" cy="12" r="5.6" fill="none" stroke="#b78a1b" stroke-width="1.6"/>'),
    ('Modes', '#34a0b4', '<circle cx="12" cy="12" r="6" fill="none" stroke="#fff" stroke-width="2"/><circle cx="12" cy="12" r="2.2" fill="#fff"/><path d="M12 2.6 V4.6 M12 19.4 V21.4 M2.6 12 H4.6 M19.4 12 H21.4 M5.4 5.4 L6.8 6.8 M17.2 17.2 L18.6 18.6 M18.6 5.4 L17.2 6.8 M6.8 17.2 L5.4 18.6" stroke="#fff" stroke-width="3" stroke-linecap="round"/>'),
    ('Permissions', '#d45a52', '<path d="M12 2.8 L20 5.8 V12 C20 16.8 16.4 19.9 12 21.4 C7.6 19.9 4 16.8 4 12 V5.8 Z" fill="#fff"/><path d="M8 12 L11 15 L16 9" fill="none" stroke="#c0453d" stroke-width="2"/>'),
    ('Îles', '#4fa564', '<rect x="4.5" y="5.5" width="15" height="13" fill="none" stroke="#fff" stroke-width="1.8" stroke-dasharray="2.4 1.8"/><rect x="9" y="9" width="6" height="6" fill="#fff"/>'),
    ('Statistiques', '#6f86a8', '<path d="M3 10 C7 3.5 17 3.5 21 10" fill="none" stroke="#fff" stroke-width="2.4" stroke-linecap="round"/><path d="M12 6.5 V21" stroke="#e7c58f" stroke-width="2.4" stroke-linecap="round"/>'),
    ('Sauvegarde', '#c98d2f', '<circle cx="12" cy="12" r="8.4" fill="none" stroke="#fff" stroke-width="2"/><path d="M12 7 V12.2 L15.6 14.2" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round"/>'),
    ('Réseau', '#9a6ed0', '<path d="M12 3.5 L20.5 7.6 L12 11.7 L3.5 7.6 Z M3.5 12 L12 16.1 L20.5 12 M3.5 16.4 L12 20.5 L20.5 16.4" fill="none" stroke="#fff" stroke-width="1.8" stroke-linejoin="round"/>'),
    ('Plugins eco', '#8a9a3a', '<path d="M5.2 20.8 L15.6 7.4" stroke="#5a3412" stroke-width="3" stroke-linecap="round"/><path d="M12.4 6.2 C14.2 3.2 18.6 2.6 21 5.2 C19.2 6.2 18.4 8.2 18.6 10.6 C16.4 10.8 14.4 9.8 13.2 8.2 Z" fill="#fff"/>'),
    ('API', '#c0628f', '<path d="M8 6.5 L2.8 12 L8 17.5 M16 6.5 L21.2 12 L16 17.5 M13.6 4.5 L10.4 19.5" fill="none" stroke="#fff" stroke-width="2.2" stroke-linecap="round"/>'),
    ('Folia', '#2f7a5b', '<path d="M4.5 19.5 C4.5 9.5 11.5 4 20 4 C20 12.5 14.5 19.5 4.5 19.5 Z" fill="#8fd18c"/><path d="M4.5 19.5 L14 10" stroke="#2f7a3b" stroke-width="1.6" stroke-linecap="round"/>'),
]
BARS = [(26, '#3f7a45'), (17, '#6a7a8d'), (31, '#c28b2e'), (21, '#2f93a8'), (35, '#b53b36'), (15, '#6f7a8d'), (28, '#d29a31'), (22, '#3a8a5a'), (33, '#2d86a3'), (18, '#7c63d6')]


def number_headings(body):
    entries, chapter, section = [], 0, 0

    def mark(match):
        nonlocal chapter, section
        level, title = int(match.group(1)), match.group(2)
        if level == 1:
            chapter, section, number = chapter + 1, 0, str(chapter + 1)
        else:
            section += 1
            number = '%d.%d' % (chapter, section)
        entries.append((level, number, title))
        return '<h%d id="h%d"><span>%s</span>%s</h%d>' % (level, len(entries) - 1, number, title, level)

    return re.sub(r'<h([12])[^>]*>(.*?)</h\1>', mark, body), entries


def page_html(body, entries, pages, n_commands, n_permissions):
    toc = ''.join('<a class="l%d" href="#h%d">%s&ensp;%s<i></i><b>%s</b></a>' % (lvl, i, num, title, pages.get(i, '00'))
                  for i, (lvl, num, title) in enumerate(entries))
    tiles = ''.join('<div><i style="background:%s"><svg viewBox="0 0 24 24">%s</svg></i>%s</div>' % (color, icon, name) for name, color, icon in TILES)
    pills = ''.join('<span>%s</span>' % p for p in ('%d commandes' % n_commands, '%d permissions' % n_permissions, '3 stockages', '4 placeholders', 'Modes personnalisables'))
    bars = ''.join('<i style="height:%dmm;background:%s"></i>' % b for b in BARS)
    cover = ('<section class="cover"><div class="plat">BUKKIT · SPIGOT · PAPER · FOLIA</div><div class="title">NovaProfil</div>'
             '<div class="sub">Documentation complète</div><div class="tiles">%s</div><div class="pills">%s</div>'
             '<div class="box"><b>Éditeur · NovaDev</b><div>Version %s</div><div>%s</div></div><div class="bars">%s</div></section>'
             ) % (tiles, pills, VERSION, date.today().strftime('%d/%m/%Y'), bars)
    return ('<!doctype html><html lang="fr"><head><meta charset="utf-8"><title>NovaProfil - Documentation complète</title>'
            '<style>%s</style></head><body>%s<nav class="toc"><h2>Sommaire</h2>%s</nav><main>%s</main></body></html>') % (CSS, cover, toc, body)


def render(text, pdf):
    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as tmp:
        source = Path(tmp, 'doc.html')
        source.write_text(text, encoding='utf-8')
        subprocess.run([BROWSER, '--headless=new', '--disable-gpu', '--user-data-dir=' + str(Path(tmp, 'profile')),
                        '--no-pdf-header-footer', '--generate-pdf-document-outline', '--print-to-pdf=' + str(pdf), source.as_uri()],
                       check=True, capture_output=True, timeout=90)


def pdf_pages(data):
    """Objets du PDF de Chromium et numéros d'objet de ses pages, dans l'ordre."""
    objects = {int(n): body for n, body in re.findall(r'(?:^|\n)(\d+) 0 obj\s(.*?)\sendobj', data, re.S)}
    order = []

    def walk(number):
        kids = re.search(r'/Kids\s*\[(.*?)\]', objects[number], re.S)
        if kids:
            for kid in re.findall(r'(\d+) 0 R', kids.group(1)):
                walk(int(kid))
        else:
            order.append(number)

    catalog = next(o for o in objects.values() if '/Type /Catalog' in o)
    walk(int(re.search(r'/Pages (\d+) 0 R', catalog).group(1)))
    return objects, order


def locate(pdf):
    """Page de chaque titre, lue dans les destinations nommées écrites par Chromium."""
    data = pdf.read_bytes().decode('latin-1')
    order = pdf_pages(data)[1]
    found = re.findall(r'[/(]h(\d+)\)?\s*\[(\d+) 0 R', data)
    return {int(i): order.index(int(page)) + 1 for i, page in found}, len(order)


def paint(pdf):
    """Fond des pages intérieures : un tour du cercle chromatique, ajouté sous le contenu par une mise à jour du PDF."""
    data = pdf.read_bytes().decode('latin-1')
    objects, order = pdf_pages(data)
    trailer, previous = re.findall(r'trailer\s*<<(.*?)>>\s*startxref\s+(\d+)', data, re.S)[-1]
    size = int(re.search(r'/Size (\d+)', trailer).group(1))
    out, offsets, inner = data if data.endswith('\n') else data + '\n', {}, order[1:]

    def add(number, body):
        nonlocal out
        offsets[number] = len(out)
        out += '%d 0 obj\n%s\nendobj\n' % (number, body)

    for k, page in enumerate(inner):
        width, height = map(float, re.search(r'/MediaBox \[0 0 ([\d.]+) ([\d.]+)]', objects[page]).groups())
        bands = ''
        for j in range(8):
            r, g, b = colorsys.hls_to_rgb((k / len(inner) + j / 105) % 1, .925 - .008 * j, .7)
            bands += '%.3f %.3f %.3f rg 0 %.2f %.2f %.2f re f\n' % (r, g, b, height * (7 - j) / 8, width, height / 8 + .6)
        add(size + k, '<</Length %d>>\nstream\nq\n%sQ\nendstream' % (len(bands) + 4, bands))
        body, count = re.subn(r'/Contents (\d+ 0 R)', '/Contents [%d 0 R \\1]' % (size + k), objects[page])
        assert count == 1, 'page %d sans contenu simple' % (k + 2)
        add(page, body)
    start = len(out)
    out += 'xref\n' + ''.join('%d 1\n%010d 00000 n \n' % (n, offsets[n]) for n in sorted(offsets))
    trailer = re.sub(r'/Size \d+', '/Size %d' % (size + len(inner)), re.sub(r'/Prev \d+', '', trailer))
    out += 'trailer\n<<%s /Prev %s>>\nstartxref\n%d\n%%%%EOF\n' % (trailer.strip(), previous, start)
    pdf.write_bytes(out.encode('latin-1'))


def main():
    OUT.parent.mkdir(exist_ok=True)
    body, n_commands, n_permissions = content()
    body, entries = number_headings(body)
    pages = {}
    for _ in range(4):
        render(page_html(body, entries, pages, n_commands, n_permissions), OUT)
        found, total = locate(OUT)
        assert len(found) == len(entries), 'titres localisés : %d sur %d' % (len(found), len(entries))
        if found == pages:
            break
        pages = found
    else:
        raise SystemExit('Le sommaire ne se stabilise pas')
    paint(OUT)
    print('%s : %d pages, %d titres, %d Ko' % (OUT.name, total, len(entries), OUT.stat().st_size // 1024))


if __name__ == '__main__':
    main()
