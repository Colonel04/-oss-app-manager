import unittest
from dataclasses import dataclass, replace
from hashlib import sha256

@dataclass(frozen=True)
class Method:
    artifact: str
    dex: str
    descriptor: str
    prototype: str

@dataclass(frozen=True)
class State:
    stack: tuple
    wide: int = 0
    heap: tuple = ()
    result: object = None

class Reference:
    def __init__(self, entry, catalog):
        self.state = State((entry,))
        self.catalog = tuple(catalog)
        self.events = []
    def step(self, op, arg=None):
        old = self.state
        if op == 'call':
            matches = [m for m in self.catalog if (m.descriptor,m.prototype)==arg]
            if len(matches)!=1: return 'AMBIGUOUS' if matches else 'MISSING'
            new = replace(old, stack=old.stack+(matches[0],))
        elif op == 'wide':
            if not 0 <= arg < 2**64: return 'LIMIT'
            new = replace(old,wide=arg)
        elif op == 'branch':
            if arg is None: return 'UNKNOWN'
            new = replace(old,result=bool(arg))
        elif op == 'return':
            if len(old.stack)<2: return 'UNSUPPORTED'
            new = replace(old,stack=old.stack[:-1],result=arg)
        elif op == 'heap':
            new = replace(old,heap=old.heap+(arg,))
        else: return 'UNSUPPORTED'
        self.events.append((len(self.events),op,arg,old,new))
        self.state=new
        return 'OK'
    def undo(self):
        self.state=self.events.pop()[3]

class Contracts(unittest.TestCase):
    def setUp(self):
        self.a=Method('apk','classes.dex','LA;','run()V')
        self.b=Method('apk','classes2.dex','LB;','run()J')
        self.r=Reference(self.a,[self.a,self.b])
    def test_identity(self):
        self.assertNotEqual(self.a,replace(self.a,dex='classes2.dex'))
    def test_revision(self):
        self.assertNotEqual(sha256(b'a').digest(),sha256(b'b').digest())
    def test_call_return(self):
        self.assertEqual(self.r.step('call',('LB;','run()J')),'OK')
        self.assertEqual(self.r.state.stack[-1],self.b)
        self.assertEqual(self.r.step('return',7),'OK')
        self.assertEqual(self.r.state.result,7)
    def test_wide(self):
        self.assertEqual(self.r.step('wide',2**64-1),'OK')
        self.assertEqual(self.r.state.wide,2**64-1)
        self.assertEqual(self.r.step('wide',2**64),'LIMIT')
    def test_unknown_atomic(self):
        old=self.r.state
        self.assertEqual(self.r.step('branch'),'UNKNOWN')
        self.assertEqual(self.r.state,old)
        self.assertEqual(self.r.events,[])
    def test_duplicate(self):
        self.r.catalog+=(replace(self.b,dex='classes3.dex'),)
        self.assertEqual(self.r.step('call',('LB;','run()J')),'AMBIGUOUS')
        self.assertFalse(self.r.events)
    def test_missing(self):
        self.assertEqual(self.r.step('call',('LC;','run()V')),'MISSING')
        self.assertFalse(self.r.events)
    def test_replay_heap(self):
        inputs=[('wide',7),('heap',('object1','field',9)),('branch',True)]
        for op,arg in inputs: self.r.step(op,arg)
        events=self.r.events[:]
        for _ in inputs: self.r.undo()
        self.assertEqual(self.r.state,State((self.a,)))
        for op,arg in inputs: self.r.step(op,arg)
        self.assertEqual(self.r.events,events)

if __name__=='__main__': unittest.main()
