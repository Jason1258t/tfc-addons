"""Read-only checks of the local model graph. External packs are never fetched."""

import json
import re
from pathlib import Path


def resource_id(folder, path):
    return f'{folder.parent.name}:{path.relative_to(folder).with_suffix("").as_posix()}'


def valid_uv(uv):
    return (
        isinstance(uv, list)
        and len(uv) == 4
        and all(type(value) in (float, int) and 0 <= value <= 16 for value in uv)
    )


def validate(root, namespace, external=()):
    """Check all JSON models/states under assets/, including overrides of other namespaces."""
    root = Path(root)
    errors = set()
    models = {}
    states = {}
    textures = {
        resource_id(p, file) for p in root.glob('*/textures') for file in p.rglob('*.png') if file.is_file()
    }
    for kind, index in [('models', models), ('blockstates', states)]:
        for folder in root.glob(f'*/{kind}'):
            for path in folder.rglob('*.json'):
                key = resource_id(folder, path)
                try:
                    data = json.loads(path.read_text(encoding='utf-8'))
                    if not isinstance(data, dict):
                        raise ValueError('expected JSON object')
                    index[key] = data
                except ValueError as exc:
                    errors.add(f'{path}: {exc}')

    if not any(key.startswith(namespace + ':') for key in models):
        errors.add(f'{root}: no models for {namespace}')

    def ref(source, value, kind='model'):
        if not isinstance(value, str) or not re.fullmatch(r'(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+', value):
            errors.add(f'{source}: invalid {kind} reference {value!r}')
            return
        key = value if ':' in value else 'minecraft:' + value
        ns, name = key.split(':')
        if any(part in ('', '.', '..') for part in name.split('/')):
            errors.add(f'{source}: invalid {kind} path {key}')
        elif key in (models if kind == 'model' else textures):
            return key
        elif ns == namespace or ns not in external:
            errors.add(f'{source}: missing {kind} {key}')

    def variants(source, entries):
        choices = entries if isinstance(entries, list) else [entries]
        if not choices:
            errors.add(f'{source}: empty model list')
        for choice in choices:
            ref(source, choice.get('model') if isinstance(choice, dict) else None)

    for name, state in states.items():
        source = f'blockstates/{name}'
        try:
            if not (state.get('variants') or state.get('multipart')):
                errors.add(f'{source}: no variants or multipart')
            for variant, entries in state.get('variants', {}).items():
                variants(f'{source} [{variant}]', entries)
            for i, part in enumerate(state.get('multipart', [])):
                variants(f'{source} multipart[{i}]', part.get('apply'))
        except (AttributeError, TypeError):
            errors.add(f'{source}: malformed blockstate')

    parents = {key: ref(key, data['parent']) for key, data in models.items() if 'parent' in data}
    for key, model in models.items():
        chain = []
        current = key
        while current:
            if current in chain:
                errors.add(f'{key}: parent cycle at {current}')
                break
            chain.append(current)
            current = parents.get(current)

        slots = {}
        elements = []
        try:
            for parent in reversed(chain):
                data = models[parent]
                slots.update(data.get('textures', {}))
                elements = data.get('elements', elements)

            def texture(value):
                seen = set()
                while isinstance(value, str) and value.startswith('#'):
                    if value in seen:
                        errors.add(f'{key}: texture cycle at {value}')
                        return
                    if value[1:] not in slots:
                        errors.add(f'{key}: missing texture slot {value}')
                        return
                    seen.add(value)
                    value = slots[value[1:]]
                ref(key, value, 'texture')

            for value in slots.values():
                texture(value)
            for i, element in enumerate(elements):
                for side, face in element['faces'].items():
                    texture(face.get('texture'))
                    if 'uv' in face and not valid_uv(face['uv']):
                        errors.add(f'{key}: invalid UV at elements[{i}].faces.{side}: {face["uv"]}')
            for override in model.get('overrides', []):
                ref(key, override.get('model'))
        except (AttributeError, KeyError, TypeError, ValueError):
            errors.add(f'{key}: malformed model')
    return len(models), len(states), sorted(errors)
