"""Validate local score evidence before writing a training result."""
import math

def validate_score(value, score):
    version='rsagi-speedrun-v1'
    """Reject inconsistent or invented progress before persisting a score."""
    if type(score) not in (int,float) or not math.isfinite(score) or not 0<=score<=80:raise ValueError('invalid game score')
    weights={'basic_materials':5,'metal_equipment':5,'nether':8,'blaze_material':7,
             'ender_pearl':5,'ender_eye':5,'portal_room':5,'end':5}
    if not isinstance(value,dict) or not isinstance(value.get('progress'),dict):raise ValueError('invalid score breakdown')
    progress=value['progress'];milestones=progress.get('milestones')
    if not isinstance(milestones,list) or any(not isinstance(x,str) or x not in weights for x in milestones) or len(set(milestones))!=len(milestones):raise ValueError('invalid milestones')
    observed=sum(weights[x] for x in milestones);floor=45 if 'end' in milestones else 40 if 'portal_room' in milestones else 0
    p=max(observed,floor)
    if type(progress.get('score')) is not int or progress['score']!=p or type(progress.get('observed_score')) is not int or progress['observed_score']!=observed or type(progress.get('route_floor_bonus')) is not int or progress['route_floor_bonus']!=p-observed:
        raise ValueError('inconsistent progress score')
    damage=value.get('dragon_damage');crystals=value.get('initial_crystals')
    if type(damage) not in (int,float) or not math.isfinite(damage) or not 0<=damage<=200 or type(crystals) is not int or not 0<=crystals<=10:raise ValueError('invalid contribution amounts')
    dragon=25*damage/200;crystal=crystals;dragon_only=35*damage/200
    combat=max(dragon_only,dragon+crystal) if version=='rsagi-speedrun-v2' else dragon+crystal
    expected={'dragon_score':dragon,'crystal_score':crystal,'game_score':p+combat}
    if version=='rsagi-speedrun-v2':expected.update({'dragon_only_score':dragon_only,'combat_score':combat})
    for key,amount in expected.items():
        v=value.get(key)
        if type(v) not in (int,float) or not math.isfinite(v) or not math.isclose(v,amount,abs_tol=1e-7):raise ValueError('inconsistent contribution score')
    if not math.isclose(score,expected['game_score'],abs_tol=1e-7):raise ValueError('score total mismatch')
    result={'progress':{'score':p,'observed_score':observed,'route_floor_bonus':p-observed,'milestones':sorted(milestones)},
            'dragon_damage':damage,'initial_crystals':crystals,**expected}
    return result
